// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot;
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord;
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerProfileCodec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PolicyProbe extends JavaPlugin implements Listener {
    private final String phase = System.getProperty("policy.phase");
    private final AtomicBoolean builderAttempt = new AtomicBoolean();
    private final AtomicBoolean observerAttempt = new AtomicBoolean();
    private boolean started;
    private boolean failed;

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        later(2400, () -> { throw new AssertionError("scenario timed out"); });
        if (phase.equals("newcreative")) {
            later(600, () -> {
                need(builderAttempt.get() && observerAttempt.get(), "both first-time login attempts");
                need(Bukkit.getOnlinePlayers().isEmpty(), "new Creative logins refused");
                finish();
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void attempt(AsyncPlayerPreLoginEvent event) {
        if (event.getName().equals("PlanEight")) builderAttempt.set(true);
        if (event.getName().equals("ObserverNine")) observerAttempt.set(true);
        getLogger().info("POLICY INPUT prelogin " + event.getName() + " " + event.getLoginResult());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        getLogger().info("POLICY JOIN " + p.getName() + " " + p.getGameMode());
        if (!p.getName().equals("PlanEight") && !p.getName().equals("ObserverNine")) {
            fail(new AssertionError("unexpected player"));
            return;
        }
        if (!phase.equals("seed") && !phase.equals("repaired") && p.getName().equals("PlanEight")) {
            fail(new AssertionError("saved Creative joined during recovery"));
            return;
        }
        if (phase.equals("newcreative")) {
            fail(new AssertionError("new Creative joined during recovery"));
            return;
        }
        later(5, this::startWhenReady);
    }

    private void startWhenReady() {
        Player builder = Bukkit.getPlayerExact("PlanEight");
        Player observer = Bukkit.getPlayerExact("ObserverNine");
        if (started || observer == null || ((phase.equals("seed") || phase.equals("repaired")) && builder == null)) return;
        started = true;
        switch (phase) {
            case "seed" -> saveCreativeInventory(builder, observer);
            case "invalid" -> checkRecoveryModes(observer);
            case "rejoin" -> checkRestoredSpectator(observer);
            case "forced" -> checkForcedSurvival(observer);
            case "repaired" -> checkRepairedAdmission(builder, observer);
            default -> throw new AssertionError("unexpected phase " + phase);
        }
    }

    private void saveCreativeInventory(Player builder, Player observer) {
        need(builder.getGameMode() == GameMode.SURVIVAL && observer.getGameMode() == GameMode.SURVIVAL,
            "both start Survival");
        builder.getInventory().setItem(0, new ItemStack(Material.IRON_INGOT, 7));
        builder.getInventory().setItemInOffHand(new ItemStack(Material.SHIELD, 1));
        builder.setGameMode(GameMode.CREATIVE);
        later(8, () -> {
            need(builder.getGameMode() == GameMode.CREATIVE, "builder switched to Creative");
            builder.getInventory().setItem(0, new ItemStack(Material.EMERALD, 17));
            builder.getInventory().setItemInOffHand(new ItemStack(Material.TORCH, 11));
            original(builder);
            builder.saveData();
            observer.saveData();
            getLogger().info("POLICY INPUT builder Creative inventory and equipment saved");
            finish();
        });
    }

    private void checkRecoveryModes(Player observer) {
        need(observer.getGameMode() == GameMode.SURVIVAL, "saved Survival admitted");
        observer.setGameMode(GameMode.CREATIVE);
        need(observer.getGameMode() == GameMode.SURVIVAL, "Creative denied in recovery");
        observer.setGameMode(GameMode.ADVENTURE);
        later(8, () -> {
            need(observer.getGameMode() == GameMode.ADVENTURE, "Adventure allowed");
            observer.setGameMode(GameMode.SPECTATOR);
            later(8, () -> {
                need(observer.getGameMode() == GameMode.SPECTATOR, "Spectator allowed");
                observer.saveData();
                settleRecovery();
            });
        });
    }

    private void checkRestoredSpectator(Player observer) {
        need(observer.getGameMode() == GameMode.SPECTATOR, "saved Spectator restored");
        observer.setGameMode(GameMode.ADVENTURE);
        later(8, () -> {
            need(observer.getGameMode() == GameMode.ADVENTURE, "switch back to Adventure");
            observer.saveData();
            settleRecovery();
        });
    }

    private void checkForcedSurvival(Player observer) {
        need(observer.getGameMode() == GameMode.SURVIVAL, "server forces Survival");
        observer.setGameMode(GameMode.CREATIVE);
        need(observer.getGameMode() == GameMode.SURVIVAL, "Creative still denied");
        observer.saveData();
        settleRecovery();
    }

    private void checkRepairedAdmission(Player builder, Player observer) {
        original(builder);
        need(observer.getGameMode() == GameMode.SURVIVAL, "observer restored Survival");
        observer.setGameMode(GameMode.CREATIVE);
        later(8, () -> {
            need(observer.getGameMode() == GameMode.CREATIVE, "fresh Creative switch succeeds");
            observer.setGameMode(GameMode.SURVIVAL);
            later(8, () -> {
                need(observer.getGameMode() == GameMode.SURVIVAL &&
                    builder.getGameMode() == GameMode.CREATIVE, "observer returned to Survival");
                prepareReload(builder, observer);
            });
        });
    }

    private void settleRecovery() {
        later(100, () -> {
            need(builderAttempt.get() && observerAttempt.get(), "both login attempts observed");
            need(Bukkit.getPlayerExact("PlanEight") == null, "saved Creative stays out");
            finish();
        });
    }

    private final Block[] marked = new Block[3];
    private final byte[][] marks = new byte[3][];
    private Block ordinary;
    private byte[] profileBytes;

    private void prepareReload(Player builder, Player observer) {
        original(builder);
        checkRecord(builder, PlayerMode.CREATIVE, PlayerMode.SURVIVAL);
        for (String node : new String[] {"sharecontrol.command.inspect", "sharecontrol.command.mark",
            "sharecontrol.command.unmark", "sharecontrol.bypass.protected-break"}) {
            var permission = Bukkit.getPluginManager().getPermission(node);
            var expected = node.contains("bypass") ? PermissionDefault.FALSE : PermissionDefault.OP;
            need(permission != null && permission.getDefault() == expected, "permission default " + node);
            need(!observer.hasPermission(node), "observer has no " + node);
        }
        placeOreFixtures(builder);
        later(8, () -> captureReloadBaseline(builder, observer));
    }

    private void placeOreFixtures(Player builder) {
        var loc = builder.getLocation();
        int x = loc.getBlockX() + 5, z = loc.getBlockZ();
        int y = loc.getWorld().getHighestBlockYAt(x, z) + 2;
        for (int i = 0; i < marked.length; i++) {
            var block = loc.getWorld().getBlockAt(x + i * 2, y, z);
            need(block.getType().isAir(), "empty placement fixture");
            var previous = block.getState();
            block.setType(Material.DIAMOND_ORE, false);
            // Public event fixture, with the physical placement applied by the test.
            var event = new BlockPlaceEvent(block, previous, block.getRelative(BlockFace.DOWN),
                new ItemStack(Material.DIAMOND_ORE), builder, true, EquipmentSlot.HAND);
            Bukkit.getPluginManager().callEvent(event);
            need(!event.isCancelled() && event.canBuild(), "Creative ore placement accepted");
            marked[i] = block;
        }
        ordinary = loc.getWorld().getBlockAt(x, y, z + 2);
        need(ordinary.getType().isAir(), "empty ordinary fixture");
        ordinary.setType(Material.DIAMOND_ORE, false);
    }

    private void captureReloadBaseline(Player builder, Player observer) {
        for (int i = 0; i < marked.length; i++) {
            marks[i] = mark(marked[i]);
            need(marks[i] != null && marks[i].length > 0, "real Creative mark " + i);
        }
        need(mark(ordinary) == null, "ordinary ore unmarked");
        profileBytes = profileBytes(builder);
        reloadPolicy(builder, observer, false);
    }

    private byte[] mark(Block block) {
        var key = new NamespacedKey("sharecontrol",
            "block_mark_" + block.getX() + "_" + block.getY() + "_" + block.getZ());
        return block.getChunk().getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
    }

    private byte[] profileBytes(Player p) {
        var share = Bukkit.getPluginManager().getPlugin("ShareControl");
        var bytes = p.getPersistentDataContainer().get(new NamespacedKey(share, "player_profiles"),
            PersistentDataType.BYTE_ARRAY);
        need(bytes != null, "profile bytes present");
        return bytes;
    }

    private ProfileRecord record(Player p) {
        var decoded = PlayerProfileCodec.INSTANCE.decode(profileBytes(p));
        need(decoded instanceof PlayerProfileCodec.DecodeResult.Decoded, "profile decoded");
        return ((PlayerProfileCodec.DecodeResult.Decoded) decoded).getRecord();
    }

    private void snapshot(InventorySnapshot s, Material hand, int count, Material offhand, int offCount) {
        var slots = s.getSlots();
        need(slots.get(0) != null, "saved hotbar present");
        need(new ItemStack(hand, count).equals(ItemStack.deserializeBytes(slots.get(0).bytes())),
            "saved hotbar " + hand);
        // Compare the second stack here. Check its equipment slot on the live player after activation.
        int other = -1;
        for (int i = 1; i < slots.size(); i++) {
            if (slots.get(i) == null) continue;
            need(other == -1, "no extra saved slot " + i);
            other = i;
        }
        need(other > 0 && new ItemStack(offhand, offCount).equals(ItemStack.deserializeBytes(slots.get(other).bytes())),
            "saved second stack " + offhand);
        getLogger().info("POLICY INPUT saved " + hand + " x" + count + " and " + offhand + " x" + offCount
            + " in slots 0 and " + other + " of " + slots.size());
    }

    private void checkRecord(Player p, PlayerMode active, PlayerMode inactive) {
        var record = record(p);
        need(record.getActiveMode() == active && record.getTransition() == null && record.getQuarantine() == null,
            "settled profile " + active);
        var saved = record.getInactive().get(inactive);
        need(saved != null, "inactive profile " + inactive);
        if (inactive == PlayerMode.SURVIVAL)
            snapshot(saved, Material.IRON_INGOT, 7, Material.SHIELD, 1);
        else snapshot(saved, Material.EMERALD, 17, Material.TORCH, 11);
    }

    private void survival(Player p) {
        need(p.getGameMode() == GameMode.SURVIVAL &&
            new ItemStack(Material.IRON_INGOT, 7).equals(p.getInventory().getItem(0)) &&
            new ItemStack(Material.SHIELD).equals(p.getInventory().getItemInOffHand()), "Survival items restored");
        checkRecord(p, PlayerMode.SURVIVAL, PlayerMode.CREATIVE);
    }

    private void checkUnchanged(Player builder) {
        original(builder);
        checkRecord(builder, PlayerMode.CREATIVE, PlayerMode.SURVIVAL);
        need(Arrays.equals(profileBytes, profileBytes(builder)), "reload preserves profile bytes");
        checkRemainingMarks();
    }

    private void reloadPolicy(Player builder, Player observer, boolean valid) {
        try {
            var data = Bukkit.getPluginManager().getPlugin("ShareControl").getDataFolder().toPath();
            var config = data.resolve("config.yml");
            String old = Files.readString(config);
            String world = builder.getWorld().getName();
            String updated;
            if (valid) {
                need(old.contains("  marked-block-break: [protect]") && old.contains("  console: es") &&
                    old.contains("    creative-admission: false"), "expected rejected proposal");
                updated = old.replace("  marked-block-break: [protect]", "  marked-block-break: protect");
            } else {
                need(old.contains("  console: en") && old.contains("worlds: {}") &&
                    old.contains("  marked-block-break: protect"), "expected valid settings");
                updated = old.replace("  console: en", "  console: es")
                    .replace("worlds: {}", "worlds:\n  " + world + ":\n    creative-admission: false")
                    .replace("  marked-block-break: protect", "  marked-block-break: [protect]");
            }
            Files.writeString(data.resolve("locales/es.properties"), "base.version=POLICY_VERSION_ES {version}.\n");
            Files.writeString(config, updated);
            need(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "sc reload"), "reload command dispatched");
            observeReload(builder, observer, valid, world);
        } catch (Exception failure) {
            throw new IllegalStateException("cannot prepare reload", failure);
        }
    }

    private void observeReload(Player builder, Player observer, boolean valid, String world) {
        checkUnchanged(builder);
        if (!valid) {
            getLogger().info("POLICY REJECTED");
            waitForRejected(builder, observer, 0);
            return;
        }
        getLogger().info("POLICY RELOAD DONE " + world);
        later(20, () -> {
            checkUnchanged(builder);
            need(builder.getWorld().getName().equals(world), "same world after reload");
            builder.setGameMode(GameMode.SURVIVAL);
            later(8, () -> {
                survival(builder);
                builder.setGameMode(GameMode.CREATIVE);
                need(builder.getGameMode() == GameMode.SURVIVAL, "world overlay denies Creative after reload");
                survival(builder);
                checkRemainingMarks();
                getLogger().info("POLICY INPUT world admission denied after reload");
                later(80, this::finish);
            });
        });
    }

    private void waitForRejected(Player builder, Player observer, int attempts) {
        later(5, () -> {
            need(attempts < 120, "shell checked rejected reload");
            if (!Files.exists(Path.of("/work/policy/rejected.checked"))) {
                waitForRejected(builder, observer, attempts + 1);
                return;
            }
            checkUnchanged(builder);
            builder.setGameMode(GameMode.SURVIVAL);
            later(8, () -> {
                survival(builder);
                builder.setGameMode(GameMode.CREATIVE);
                later(8, () -> {
                    original(builder);
                    checkRecord(builder, PlayerMode.CREATIVE, PlayerMode.SURVIVAL);
                    checkRemainingMarks();
                    profileBytes = profileBytes(builder);
                    getLogger().info("POLICY REQUEST UPDATE");
                    waitForUpdate(builder, observer, 0);
                });
            });
        });
    }

    private void waitForUpdate(Player builder, Player observer, int attempts) {
        later(5, () -> {
            need(attempts < 120, "shell observed failed update check");
            if (!Files.exists(Path.of("/work/policy/update.checked"))) {
                waitForUpdate(builder, observer, attempts + 1);
                return;
            }
            checkUnchanged(builder);
            need(observer.getGameMode() == GameMode.SURVIVAL, "observer remains Survival");
            need(!observer.breakBlock(marked[0]), "ordinary Survival cannot break marked ore");
            checkRemainingMarks();
            need(observer.breakBlock(ordinary), "ordinary ore breaks during update outage");
            need(ordinary.getType().isAir() && mark(ordinary) == null, "ordinary ore removed");
            getLogger().info("POLICY INPUT protected ore retained and ordinary ore mined during outage");
            var grant = observer.addAttachment(this, "sharecontrol.bypass.protected-break", true);
            need(observer.hasPermission("sharecontrol.bypass.protected-break") &&
                !observer.hasPermission("sharecontrol.command.inspect") &&
                !observer.hasPermission("sharecontrol.command.mark") &&
                !observer.hasPermission("sharecontrol.command.unmark"), "only bypass granted");
            need(observer.breakBlock(marked[1]), "bypass breaks marked ore");
            later(8, () -> {
                need(marked[1].getType().isAir() && mark(marked[1]) == null, "bypassed ore and mark removed");
                observer.removeAttachment(grant);
                need(!observer.hasPermission("sharecontrol.bypass.protected-break"), "bypass revoked");
                need(!observer.breakBlock(marked[2]), "new marked ore protected after revocation");
                need(marked[2].getType() == Material.DIAMOND_ORE &&
                    Arrays.equals(marks[2], mark(marked[2])), "revoked mark preserved");
                // The bypassed block was intentionally removed by the test.
                getLogger().info("POLICY INPUT independent bypass allowed removal then protected after revocation");
                marks[1] = null;
                checkRemainingMarks();
                profileBytes = profileBytes(builder);
                reloadPolicy(builder, observer, true);
            });
        });
    }

    private void checkRemainingMarks() {
        for (int i = 0; i < marked.length; i++) {
            if (marks[i] == null) need(marked[i].getType().isAir() && mark(marked[i]) == null, "removed mark " + i);
            else need(marked[i].getType() == Material.DIAMOND_ORE && Arrays.equals(marks[i], mark(marked[i])),
                "unchanged mark " + i);
        }
    }

    private void original(Player p) {
        need(p != null && p.getGameMode() == GameMode.CREATIVE, "builder Creative restored");
        need(new ItemStack(Material.EMERALD, 17).equals(p.getInventory().getItem(0)), "Creative hotbar restored");
        need(new ItemStack(Material.TORCH, 11).equals(p.getInventory().getItemInOffHand()), "Creative offhand restored");
    }

    private void finish() {
        if (failed) return;
        getLogger().info("POLICY PASS " + phase);
        Bukkit.shutdown();
    }

    private void later(long ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (failed) return;
            try { action.run(); } catch (Throwable failure) { fail(failure); }
        }, ticks);
    }

    private void fail(Throwable failure) {
        if (failed) return;
        failed = true;
        getLogger().log(java.util.logging.Level.SEVERE, "POLICY FAIL " + phase, failure);
        Bukkit.shutdown();
    }

    private static void need(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
