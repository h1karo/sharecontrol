// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.core.profiles.*;
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot;
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileModeListener;
import ru.h1karo.sharecontrol.paper.event.profiles.transition.LiveProfile;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileItemGuard;
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerProfileCodec;
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles;
import java.util.*;
import java.util.function.Consumer;

public final class ProfileProbe extends JavaPlugin implements Listener {
    private final String phase = System.getProperty("profile.phase");
    private JavaPlugin share;
    private boolean cancelledKick, changedDuringAdmission;
    private World admissionWorld;
    private final GameMode nestedMode = switch (phase) {
        case "nested" -> GameMode.ADVENTURE;
        case "same", "once" -> GameMode.SURVIVAL;
        default -> null;
    };
    private final List<GameMode> nestedRequests = new ArrayList<>();
    private ProfileTransition nestedTransition;
    private PlayerGameModeChangeEvent vetoedFallback;

    public void onEnable() {
        share = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
        Bukkit.getPluginManager().registerEvents(this, this);
        check(share != null && share.isEnabled(), "candidate enabled");
        var handlers = Arrays.stream(PlayerJoinEvent.getHandlerList().getRegisteredListeners())
            .filter(r -> r.getPlugin() == share && r.getListener() instanceof ProfileModeListener)
            .toList();
        check(handlers.size() == 1, "one profile listener");
        if (phase.equals("dual")) {
            admissionWorld = new WorldCreator("qualification-admission").type(WorldType.FLAT)
                .generateStructures(false).createWorld();
            check(admissionWorld != null, "admission world created");
        }
        later(1000, () -> { throw new AssertionError("no completed profile scenario"); });
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void seed(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        check(p.getName().equals("PlanEight"), "expected player");
        if (phase.equals("first") || phase.equals("dual") || phase.equals("none") ||
            phase.equals("worldonly") || nestedMode != null || phase.equals("cancelkick") || phase.equals("spectator")) {
            check(!p.hasPlayedBefore() && p.getGameMode() == GameMode.CREATIVE, "fresh Creative");
            p.getInventory().setItem(2, ItemStack.of(Material.DIAMOND, 7));
            p.getInventory().setHeldItemSlot(2);
            p.getInventory().setHelmet(ItemStack.of(Material.IRON_HELMET));
            p.getInventory().setItemInOffHand(ItemStack.of(Material.ARROW, 5));
            p.getInventory().setItem(19, nestedBox());
            p.setLevel(8);
            p.setExp(0.25f);
            p.setTotalExperience(100);
            if (phase.equals("first")) {
                p.addAttachment(this, "sharecontrol.mode.creative", false);
            } else {
                if (!phase.equals("same")) p.addAttachment(this, "sharecontrol.mode.survival", false);
                if (!phase.equals("worldonly") && nestedMode == null) {
                    p.addAttachment(this, "sharecontrol.mode.creative", false);
                }
                if (phase.equals("spectator")) p.addAttachment(this, "sharecontrol.mode.adventure", false);
                if (phase.equals("none") || phase.equals("cancelkick")) {
                    p.addAttachment(this, "sharecontrol.mode.adventure", false);
                    p.addAttachment(this, "sharecontrol.mode.spectator", false);
                }
            }
        }
        if (phase.equals("source") || phase.equals("target")) p.addAttachment(this, "sharecontrol.mode.creative", true);
        if (phase.equals("rejoin")) p.addAttachment(this, "sharecontrol.mode.creative", true);
        if (!phase.equals("none")) later(5, () -> verify(p));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void replaceWorldFallback(PlayerGameModeChangeEvent event) {
        if (nestedMode == null || !event.getPlayer().isOnline()) return;
        nestedRequests.add(event.getNewGameMode());
        if (nestedRequests.size() != 1 || event.getNewGameMode() != GameMode.SURVIVAL) return;

        Player p = event.getPlayer();
        check(!event.isCancelled() && p.getGameMode() == GameMode.CREATIVE &&
            p.hasPermission("sharecontrol.mode.creative") &&
            p.hasPermission("sharecontrol.mode.survival") == phase.equals("same") &&
            p.hasPermission("sharecontrol.mode.adventure"), "world-only Survival before HIGHEST");
        event.setCancelled(true);
        if (phase.equals("once")) {
            vetoedFallback = event;
        } else {
            p.setGameMode(nestedMode);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void retryVetoedSurvival(PlayerGameModeChangeEvent event) {
        if (event != vetoedFallback) return;
        check(event.isCancelled(), "outer Survival veto still in force at MONITOR");
        event.getPlayer().setGameMode(GameMode.SURVIVAL);
    }

    // Registered after ShareControl's join listener, before the next scheduler tick.
    @EventHandler(priority = EventPriority.MONITOR)
    public void observeNestedLogin(PlayerJoinEvent event) {
        if (nestedMode == null || phase.equals("once")) return;
        Player p = event.getPlayer();
        check(nestedRequests.equals(List.of(GameMode.SURVIVAL, nestedMode)) &&
            p.getGameMode() == nestedMode, "nested " + nestedMode + " committed during veto");
        original(p);
        var transition = record(p).getTransition();
        check(transition != null && transition.getPhase() == ProfileTransition.Phase.PREPARED &&
            transition.getSource() == PlayerMode.CREATIVE && transition.getTarget() == PlayerMode.valueOf(nestedMode.name()),
            nestedMode + " still pending after login dispatch");
        check(Arrays.stream(EnchantItemEvent.getHandlerList().getRegisteredListeners())
            .anyMatch(r -> r.getPlugin() == share && r.getListener() instanceof ProfileItemGuard &&
                r.getPriority() == EventPriority.MONITOR), "profile enchant guard registered at MONITOR");
        checkEnchant(p, true, Bukkit.getPluginManager()::callEvent, "pending " + nestedMode);
        nestedTransition = transition;
    }

    // ShareControl has prepared the login transition at HIGHEST. Paper has not
    // applied the requested mode while the change event is still being dispatched.
    @EventHandler(priority = EventPriority.MONITOR)
    public void beforeFirstMode(PlayerGameModeChangeEvent event) {
        if (!phase.equals("dual") || changedDuringAdmission || event.getNewGameMode() != GameMode.ADVENTURE) return;
        var p = event.getPlayer();
        check(!event.isCancelled() && p.getGameMode() == GameMode.CREATIVE, "fallback not yet confirmed");
        check(!p.hasPermission("sharecontrol.mode.creative") &&
            !p.hasPermission("sharecontrol.mode.survival") && p.hasPermission("sharecontrol.mode.adventure"),
            "fallback uses personal permissions");
        checkEnchant(p, true, Bukkit.getPluginManager()::callEvent, "live pending");
        pendingBreak(p);
        check(p.teleport(admissionWorld.getSpawnLocation()), "world changed during admission");
        check(p.getWorld() == admissionWorld && p.getGameMode() == GameMode.CREATIVE,
            "world change did not force another mode before confirmation");
        pendingBreak(p);
        changedDuringAdmission = true;
        getLogger().info("PROFILE INPUT pending actions denied before and after world change");
    }

    // Isolate each reason with server registry values, even when live admission would force a switch.
    private void checkEnchantGuard(Player player, PlayerMode mode, boolean pending) {
        check(player.getGameMode().name().equals(mode.name()), "enchant player mode");
        var profile = pending ? new ProfileState.Unavailable(mode) : ProfileState.admitted(mode);
        var actions = new ProfileActionGuard(id -> profile, () -> PluginSettingsSnapshot.Companion.recovery());
        var listener = new ProfileItemGuard(actions);
        checkEnchant(player, true, listener::onEnchant, pending ? "pending Survival" : "restricted Creative");
    }

    private void checkEnchant(Player player, boolean blocked, Consumer<EnchantItemEvent> dispatch, String scenario) {
        var item = ItemStack.of(Material.DIAMOND_PICKAXE);
        var hint = Enchantment.EFFICIENCY;
        var event = new EnchantItemEvent(player, player.getOpenInventory(), player.getLocation().getBlock(),
            item, 1, new HashMap<>(), hint, 1, 0);
        dispatch.accept(event);
        check(event.isCancelled() == blocked && event.getItem() == item && event.getExpLevelCost() == 1 &&
            event.getEnchantsToAdd().isEmpty() && event.getEnchantmentHint() == hint, "enchant veto only");
        getLogger().info("PROFILE INPUT enchant cancelled=" + blocked + " " + scenario);
    }

    private void pendingBreak(Player p) {
        var block = p.getLocation().getBlock().getRelative(org.bukkit.block.BlockFace.EAST, 2);
        block.setType(Material.STONE, false);
        check(!p.breakBlock(block) && block.getType() == Material.STONE, "pending profile cannot break");
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void intercept(PlayerKickEvent event) {
        if (phase.equals("cancelkick") && !cancelledKick) {
            cancelledKick = true;
            event.setCancelled(true);
            getLogger().info("PROFILE INPUT cancelled kick");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void kick(PlayerKickEvent event) {
        if (phase.equals("none")) {
            check(!event.isCancelled(), "disconnect accepted");
            original(event.getPlayer());
            later(5, () -> {
                check(!event.getPlayer().isConnected(), "player disconnected");
                finish(null);
            });
        }
    }

    private void verify(Player p) {
        check(p.isConnected(), "connected");
        switch (phase) {
            case "first" -> verifyFirstAdmission(p);
            case "source" -> recoverPreparedSource(p);
            case "target" -> recoverPreparedTarget(p);
            case "rejoin" -> {
                original(p);
                finish(p);
            }
            case "dual" -> verifyNestedAdmission(p);
            case "spectator" -> {
                check(p.getGameMode() == GameMode.SPECTATOR, "Spectator follows denied Adventure");
                empty(p);
                finish(p);
            }
            case "nested", "same" -> {
                var saved = record(p);
                check(nestedTransition != null && saved.getTransition() == null &&
                    saved.getGeneration() == nestedTransition.getGeneration() &&
                    saved.getActiveMode() == nestedTransition.getTarget() && p.getGameMode() == nestedMode,
                    "nested " + nestedMode + " settled after tick");
                check(saved.getInactive().get(PlayerMode.CREATIVE).equals(nestedTransition.getSourceSnapshot()),
                    "Creative snapshot preserved");
                empty(p);
                checkEnchant(p, false, Bukkit.getPluginManager()::callEvent, "ready " + nestedMode);
                finish(p);
            }
            case "once" -> {
                check(nestedRequests.equals(List.of(GameMode.SURVIVAL, GameMode.SURVIVAL)) &&
                    p.getGameMode() == GameMode.CREATIVE, "late Survival retry requires personal permission");
                var saved = record(p);
                check(saved.getActiveMode() == PlayerMode.CREATIVE && saved.getTransition() == null &&
                    !saved.getInactive().containsKey(PlayerMode.CREATIVE), "Creative profile retained without journal");
                original(p);
                checkEnchant(p, true, Bukkit.getPluginManager()::callEvent, "world-restricted Creative");
                deniedBreak(p);
                original(p);
                finish(p);
            }
            case "worldonly" -> {
                check(p.getGameMode() == GameMode.SURVIVAL, "world-only denial forces Survival");
                empty(p);
                new TemporaryRecovery(share, p, action -> later(3, action), () -> finish(p)).verify();
            }
            case "cancelkick" -> verifyCancelledKick(p);
            default -> throw new AssertionError(phase);
        }
    }

    private void verifyFirstAdmission(Player p) {
        check(p.getGameMode() == GameMode.SURVIVAL, "personal denial falls back to Survival");
        checkEnchant(p, false, Bukkit.getPluginManager()::callEvent, "live ready Survival");
        checkEnchantGuard(p, PlayerMode.SURVIVAL, true);
        empty(p);
        p.addAttachment(this, "sharecontrol.mode.creative", true);
        prepare(p, false);
    }

    private void recoverPreparedSource(Player p) {
        check(p.getGameMode() == GameMode.SURVIVAL, "prepared source mode restored");
        empty(p);
        check(record(p).getTransition() == null, "source journal cleared");
        p.setGameMode(GameMode.CREATIVE);
        later(5, () -> {
            check(p.getGameMode() == GameMode.CREATIVE, "Creative permitted");
            original(p);
            var speed = org.bukkit.potion.PotionEffectType.SPEED;
            check(p.addPotionEffect(speed.createEffect(1200, 1)) && p.hasPotionEffect(speed), "effect applied");
            InvalidTarget.verify(p, record(p), getLogger());
            original(p);
            p.setGameMode(GameMode.SURVIVAL);
            later(5, () -> {
                empty(p);
                check(!p.hasPotionEffect(speed), "confirmed transition cleared effect");
                p.getInventory().setItem(0, ItemStack.of(Material.EMERALD, 3));
                p.saveData();
                prepare(p, true);
            });
        });
    }

    private void recoverPreparedTarget(Player p) {
        check(p.getGameMode() == GameMode.CREATIVE, "prepared target mode restored");
        checkEnchantGuard(p, PlayerMode.CREATIVE, false);
        original(p);
        check(record(p).getTransition() == null, "target journal cleared");
        p.setGameMode(GameMode.SURVIVAL);
        later(5, () -> {
            check(p.getInventory().contains(Material.EMERALD, 3) &&
                !p.getInventory().contains(Material.DIAMOND), "Survival independent");
            finish(p);
        });
    }

    private void verifyNestedAdmission(Player p) {
        check(changedDuringAdmission && p.getWorld() == admissionWorld, "nested world change confirmed");
        check(p.getGameMode() == GameMode.ADVENTURE, "Adventure follows denied Survival");
        empty(p);
        check(!p.hasPermission("sharecontrol.mode.survival"), "Survival remains denied");
        p.setGameMode(GameMode.SURVIVAL);
        check(p.getGameMode() == GameMode.ADVENTURE, "denied Survival request rejected");
        p.addAttachment(this, "sharecontrol.mode.survival", true);
        check(p.hasPermission("sharecontrol.mode.survival"), "Survival grant applied");
        p.setGameMode(GameMode.SURVIVAL);
        later(5, () -> {
            check(p.getGameMode() == GameMode.SURVIVAL, "granted Survival request accepted");
            empty(p);
            finish(p);
        });
    }

    private void verifyCancelledKick(Player p) {
        check(cancelledKick && p.getGameMode() == GameMode.CREATIVE, "cancelled kick keeps source");
        original(p);
        deniedBreak(p);
        World other = new WorldCreator("qualification-other").type(WorldType.FLAT).generateStructures(false).createWorld();
        check(other != null && p.teleport(other.getSpawnLocation()), "changed world");
        later(5, () -> {
            original(p);
            deniedBreak(p);
            finalBlockVeto(p);
        });
    }

    // Save deliberate checkpoints using the production codec and the actual player save.
    private void prepare(Player p, boolean target) {
        var record = record(p);
        var live = new LiveProfile(p);
        var source = live.capture();
        var destination = ProfileRules.INSTANCE.findTarget(record, PlayerMode.CREATIVE, live.getSize());
        var decision = ProfileRules.INSTANCE.prepare(record, destination, source);
        check(decision instanceof ProfileRules.Preparation.Prepared, "prepared transition");
        var pending = ((ProfileRules.Preparation.Prepared) decision).getRecord();
        if (target) {
            p.setGameMode(GameMode.CREATIVE);
            later(5, () -> {
                check(p.getGameMode() == GameMode.CREATIVE, "target mode applied");
                var decoded = live.decode(source);
                decoded.applyTo(p);
                check(decoded.matches(p), "restored source before restart");
                p.getInventory().getItem(0).setAmount(1);
                check(!decoded.matches(p), "live edits must not change the decoded source");
                decoded.applyTo(p);
                check(p.getInventory().contains(Material.EMERALD, 3), "independent decoded stack");
                write(p, pending);
                finish(p);
            });
        } else {
            write(p, pending);
            finish(p);
        }
    }

    private ProfileRecord record(Player p) {
        var bytes = p.getPersistentDataContainer().get(new NamespacedKey(share, "player_profiles"), PersistentDataType.BYTE_ARRAY);
        var decoded = PlayerProfileCodec.INSTANCE.decode(bytes);
        check(decoded instanceof PlayerProfileCodec.DecodeResult.Decoded, "profile decoded");
        return ((PlayerProfileCodec.DecodeResult.Decoded) decoded).getRecord();
    }

    private void write(Player p, ProfileRecord record) {
        p.getPersistentDataContainer().set(new NamespacedKey(share, "player_profiles"),
            PersistentDataType.BYTE_ARRAY, PlayerProfileCodec.INSTANCE.encode(record));
        p.saveData();
        var key = new NamespacedKey(share, "player_profiles");
        var bytes = p.getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
        var files = new PlayerFiles(() -> Bukkit.getServer().getLevelDirectory());
        check(files.readPrimary(p.getUniqueId()).contains(key, bytes),
            "checkpoint confirmed in primary player file");
    }

    // The test listener is loaded after ShareControl and can only reopen at HIGHEST.
    // MONITOR observers below only read the final decision.
    private final Set<Cancellable> tested = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Cancellable> reopened = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Cancellable> observed = Collections.newSetFromMap(new IdentityHashMap<>());

    @EventHandler(priority = EventPriority.HIGHEST)
    public void reopenPlace(BlockPlaceEvent event) { reopen(event); }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void reopenBreak(BlockBreakEvent event) { reopen(event); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observePlace(BlockPlaceEvent event) { observe(event); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeBreak(BlockBreakEvent event) { observe(event); }

    private void reopen(Cancellable event) {
        if (tested.contains(event) && event.isCancelled()) {
            event.setCancelled(false);
            if (!event.isCancelled()) reopened.add(event);
        }
    }

    private void observe(Cancellable event) {
        if (tested.contains(event) && event.isCancelled()) observed.add(event);
    }

    private void dispatchVeto(Event event, Cancellable cancellation) {
        tested.add(cancellation);
        event.callEvent();
        check(reopened.contains(cancellation), "neighbor reopened " + event.getEventName());
        check(observed.contains(cancellation) && cancellation.isCancelled(), "final veto " + event.getEventName());
        getLogger().info("PROFILE VETO " + event.getEventName() + " reopened at HIGHEST, cancelled at MONITOR");
        tested.remove(cancellation);
    }

    // Only the fixture changes blocks. No native break, placement or item delivery is invoked.
    private void finalBlockVeto(Player p) {
        var world = p.getWorld();
        var single = world.getBlockAt(11, 150, 9);
        var foot = world.getBlockAt(13, 150, 9);
        var head = world.getBlockAt(14, 150, 9);
        var mined = world.getBlockAt(15, 150, 9);
        var blocks = List.of(single, foot, head, mined, single.getRelative(0, -1, 0),
            foot.getRelative(0, -1, 0), head.getRelative(0, -1, 0));
        for (var b : List.of(single, foot, head)) b.setType(Material.AIR, false);
        for (var b : List.of(mined, single.getRelative(0, -1, 0), foot.getRelative(0, -1, 0),
            head.getRelative(0, -1, 0))) {
            b.setType(Material.STONE, false);
            b.getChunk().getPersistentDataContainer().set(BlockMarkFixture.key(b), PersistentDataType.BYTE_ARRAY,
                BlockMarkFixture.v1("stone", p.getUniqueId()));
        }
        var originalData = blocks.stream().map(b -> b.getBlockData().getAsString()).toList();
        var originalMarks = blocks.stream().map(this::markBytes).toArray(byte[][]::new);
        var originalItems = copyContents(p);
        int level = p.getLevel(), total = p.getTotalExperience();
        float progress = p.getExp();
        int drops = world.getEntitiesByClass(Item.class).size();
        int orbs = world.getEntitiesByClass(ExperienceOrb.class).size();

        var singleBefore = single.getState();
        single.setType(Material.STONE, false);
        var placement = new BlockPlaceEvent(single, singleBefore, single.getRelative(0, -1, 0),
            ItemStack.of(Material.STONE), p, true, EquipmentSlot.HAND);
        dispatchVeto(placement, placement);
        singleBefore.update(true, false);
        var previous = List.of(foot.getState(), head.getState());
        for (var b : List.of(foot, head)) {
            var bed = (org.bukkit.block.data.type.Bed) Material.WHITE_BED.createBlockData();
            bed.setFacing(org.bukkit.block.BlockFace.EAST);
            bed.setPart(b == foot ? org.bukkit.block.data.type.Bed.Part.FOOT : org.bukkit.block.data.type.Bed.Part.HEAD);
            b.setBlockData(bed, false);
        }
        var multi = new BlockMultiPlaceEvent(previous, foot.getRelative(0, -1, 0),
            ItemStack.of(Material.WHITE_BED), p, true, EquipmentSlot.HAND);
        dispatchVeto(multi, multi);
        previous.forEach(state -> state.update(true, false));
        var breaking = new BlockBreakEvent(mined, p);
        breaking.setDropItems(true);
        breaking.setExpToDrop(7);
        dispatchVeto(breaking, breaking);

        later(5, () -> {
            check(blocks.stream().map(b -> b.getBlockData().getAsString()).toList().equals(originalData),
                "all original blocks preserved");
            check(Arrays.deepEquals(originalMarks, blocks.stream().map(this::markBytes).toArray(byte[][]::new)),
                "all original marks preserved");
            check(Arrays.equals(originalItems, p.getInventory().getContents()), "all original items preserved");
            check(p.getLevel() == level && p.getTotalExperience() == total && p.getExp() == progress,
                "original experience preserved");
            check(world.getEntitiesByClass(Item.class).size() == drops &&
                world.getEntitiesByClass(ExperienceOrb.class).size() == orbs, "no item or XP entities added");
            original(p);
            finish(p);
        });
    }

    private byte[] markBytes(Block b) {
        return b.getChunk().getPersistentDataContainer().get(BlockMarkFixture.key(b), PersistentDataType.BYTE_ARRAY);
    }

    private ItemStack[] copyContents(Player p) {
        return Arrays.stream(p.getInventory().getContents()).map(item -> item == null ? null : item.clone())
            .toArray(ItemStack[]::new);
    }
    private void deniedBreak(Player p) {
        var b = p.getWorld().getBlockAt(9, 150, 9);
        b.setType(Material.STONE, false);
        check(!p.breakBlock(b) && b.getType() == Material.STONE, "unavailable profile cannot break");
    }

    private ItemStack nestedBox() {
        var box = ItemStack.of(Material.SHULKER_BOX);
        var meta = (org.bukkit.inventory.meta.BlockStateMeta) box.getItemMeta();
        var state = (org.bukkit.block.ShulkerBox) meta.getBlockState();
        state.getInventory().setItem(4, ItemStack.of(Material.AMETHYST_SHARD, 13));
        meta.setBlockState(state);
        box.setItemMeta(meta);
        return box;
    }

    private void original(Player p) {
        check(nestedBox().equals(p.getInventory().getItem(19)) &&
            ItemStack.of(Material.IRON_HELMET).equals(p.getInventory().getHelmet()) &&
            ItemStack.of(Material.ARROW, 5).equals(p.getInventory().getItemInOffHand()) &&
            p.getInventory().getItem(18) == null, "nested box, empty slot, armor and offhand");
        check(p.getInventory().getItem(2) != null &&
            p.getInventory().getItem(2).equals(ItemStack.of(Material.DIAMOND, 7)) &&
            p.getInventory().getHeldItemSlot() == 2 && p.getLevel() == 8 &&
            p.getExp() == 0.25f && p.getTotalExperience() == 100, "original slots and XP");
    }

    private void empty(Player p) {
        check(p.getInventory().isEmpty() && p.getLevel() == 0 && p.getTotalExperience() == 0,
            "no source items or XP leaked");
    }

    private void finish(Player p) {
        if (p != null) {
            check(p.getWorld().getEntitiesByClass(Item.class).isEmpty(), "no item entities");
            p.saveData();
        }
        getLogger().info("PROFILE PASS " + phase);
        Bukkit.shutdown();
    }

    private void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        getLogger().info("PROFILE OK " + label);
    }

    private void later(long ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try { action.run(); } catch (Throwable problem) {
                problem.printStackTrace();
                Bukkit.shutdown();
            }
        }, ticks);
    }
}
