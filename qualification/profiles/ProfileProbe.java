// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.core.profiles.*;
import ru.h1karo.sharecontrol.paper.event.profiles.LiveProfile;
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerProfileCodec;
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerProfiles;
import java.util.Arrays;

public final class ProfileProbe extends JavaPlugin implements Listener {
    private final String phase = System.getProperty("profile.phase");
    private JavaPlugin share;
    private boolean cancelledKick;

    public void onEnable() {
        share = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
        Bukkit.getPluginManager().registerEvents(this, this);
        check(share != null && share.isEnabled(), "candidate enabled");
        var handlers = Arrays.stream(PlayerJoinEvent.getHandlerList().getRegisteredListeners())
            .filter(r -> r.getPlugin() == share && r.getListener().getClass().getSimpleName().equals("ProfileModeListener"))
            .toList();
        check(!handlers.isEmpty() && handlers.stream().allMatch(r -> r.getListener() == handlers.getFirst().getListener()),
            "one profile listener");
        later(1000, () -> { throw new AssertionError("no completed profile scenario"); });
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void seed(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        check(p.getName().equals("PlanEight"), "expected player");
        if (phase.equals("first") || phase.equals("dual") || phase.equals("none") ||
            phase.equals("worldonly") || phase.equals("cancelkick") || phase.equals("spectator")) {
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
                p.addAttachment(this, "sharecontrol.mode.survival", false);
                if (!phase.equals("worldonly")) p.addAttachment(this, "sharecontrol.mode.creative", false);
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
            case "first" -> {
                check(p.getGameMode() == GameMode.SURVIVAL, "personal denial falls back to Survival");
                empty(p);
                p.addAttachment(this, "sharecontrol.mode.creative", true);
                prepare(p, false);
            }
            case "source" -> {
                check(p.getGameMode() == GameMode.SURVIVAL, "prepared source mode restored");
                empty(p);
                check(record(p).getTransition() == null, "source journal cleared");
                p.setGameMode(GameMode.CREATIVE);
                later(5, () -> {
                    check(p.getGameMode() == GameMode.CREATIVE, "Creative permitted");
                    original(p);
                    p.setGameMode(GameMode.SURVIVAL);
                    later(5, () -> {
                        empty(p);
                        p.getInventory().setItem(0, ItemStack.of(Material.EMERALD, 3));
                        p.saveData();
                        prepare(p, true);
                    });
                });
            }
            case "target" -> {
                check(p.getGameMode() == GameMode.CREATIVE, "prepared target mode restored");
                original(p);
                check(record(p).getTransition() == null, "target journal cleared");
                p.setGameMode(GameMode.SURVIVAL);
                later(5, () -> {
                    check(p.getInventory().contains(Material.EMERALD, 3) &&
                        !p.getInventory().contains(Material.DIAMOND), "Survival independent");
                    finish(p);
                });
            }
            case "rejoin" -> {
                original(p);
                finish(p);
            }
            case "dual" -> {
                check(p.getGameMode() == GameMode.ADVENTURE, "Adventure follows denied Survival");
                empty(p);
                finish(p);
            }
            case "spectator" -> {
                check(p.getGameMode() == GameMode.SPECTATOR, "Spectator follows denied Adventure");
                empty(p);
                finish(p);
            }
            case "worldonly" -> {
                check(p.getGameMode() == GameMode.SURVIVAL, "world-only denial forces Survival");
                empty(p);
                finish(p);
            }
            case "cancelkick" -> {
                check(cancelledKick && p.getGameMode() == GameMode.CREATIVE, "cancelled kick keeps source");
                original(p);
                deniedBreak(p);
                World other = new WorldCreator("qualification-other").type(WorldType.FLAT).generateStructures(false).createWorld();
                check(other != null && p.teleport(other.getSpawnLocation()), "changed world");
                later(5, () -> {
                    original(p);
                    deniedBreak(p);
                    finish(p);
                });
            }
            default -> throw new AssertionError(phase);
        }
    }

    // Save deliberate checkpoints using the production codec and the actual player save.
    private void prepare(Player p, boolean target) {
        var record = record(p);
        var live = new LiveProfile(p);
        var source = live.capture();
        var destination = ProfileRules.INSTANCE.target(record, PlayerMode.CREATIVE, live.getSize());
        var pending = ProfileRules.INSTANCE.prepare(record, PlayerMode.CREATIVE, source, destination);
        check(pending != null, "prepared transition");
        if (target) {
            p.setGameMode(GameMode.CREATIVE);
            later(5, () -> {
                check(p.getGameMode() == GameMode.CREATIVE, "target mode applied");
                live.apply(source, live.decode(source));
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
        check(new SavedPlayerProfiles(Bukkit.getServer().getLevelDirectory()).contains(p.getUniqueId(), key, bytes),
            "checkpoint confirmed in primary player file");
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
