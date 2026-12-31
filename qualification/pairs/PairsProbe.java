// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Arrays;

public final class PairsProbe extends JavaPlugin {
    private static final GameMode[] MODES = {
        GameMode.SURVIVAL, GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR
    };
    private final String phase = System.getProperty("pairs.phase");
    private int attempts;

    @Override public void onEnable() {
        later(this::ready);
    }

    private void ready() {
        Player first = Bukkit.getPlayerExact("PlanEight");
        Player second = Bukkit.getPlayerExact("ObserverNine");
        need(++attempts < 120, "two players did not arrive");
        if (first == null || second == null) {
            later(this::ready);
            return;
        }
        later(() -> step(first, second, 0));
    }

    private void step(Player first, Player second, int index) {
        int mode = index % MODES.length;
        boolean fill = phase.equals("prepare") && index < MODES.length;
        inspect(first, mode, fill);
        inspect(second, mode + 4, fill);
        if (index == MODES.length) {
            first.saveData();
            second.saveData();
            getLogger().info("PAIRS PASS " + phase);
            Bukkit.shutdown();
            return;
        }
        GameMode next = MODES[(index + 1) % MODES.length];
        first.setGameMode(next);
        second.setGameMode(next);
        later(() -> step(first, second, index + 1));
    }

    private void inspect(Player player, int id, boolean fill) {
        var inv = player.getInventory();
        need(player.isOnline() && player.getGameMode() == MODES[id % 4], "unexpected mode " + id);
        if (player.getGameMode() == GameMode.SPECTATOR) {
            need(inv.isEmpty() && player.getLevel() == 0 && player.getExp() == 0 &&
                player.getTotalExperience() == 0 && player.getActivePotionEffects().isEmpty(),
                "Spectator must be empty");
            getLogger().info("PAIRS INPUT " + player.getName() + " SPECTATOR empty");
            return;
        }
        var box = nestedBox(id);
        var hand = ItemStack.of(Material.DIAMOND, id + 1);
        var off = ItemStack.of(Material.ARROW, id + 2);
        var helmet = ItemStack.of(id < 4 ? Material.IRON_HELMET : Material.GOLDEN_HELMET);
        if (fill) {
            need(inv.isEmpty() && player.getLevel() == 0 && player.getExp() == 0 &&
                player.getTotalExperience() == 0, "source leaked into new profile " + id);
            inv.setItem(id, hand.clone());
            inv.setItem(19, box.clone());
            inv.setHelmet(helmet.clone());
            inv.setItemInOffHand(off.clone());
            inv.setHeldItemSlot(id);
            player.setLevel(8 + id);
            player.setExp(0.25f);
            player.setTotalExperience(100 + id);
        }
        long occupied = Arrays.stream(inv.getContents()).filter(item -> item != null && !item.isEmpty()).count();
        need(occupied == 4 && inv.getItem(18) == null, "occupied slots " + id);
        need(hand.equals(inv.getItem(id)) && inv.getHeldItemSlot() == id, "selected stack " + id);
        need(box.equals(inv.getItem(19)), "nested inventory " + id);
        need(helmet.equals(inv.getHelmet()) && off.equals(inv.getItemInOffHand()), "equipment " + id);
        need(player.getLevel() == 8 + id && player.getExp() == 0.25f &&
            player.getTotalExperience() == 100 + id, "experience " + id);
        getLogger().info("PAIRS INPUT " + player.getName() + " " + player.getGameMode() +
            " slot=" + id + " xp=" + player.getTotalExperience() + " nested=" + (id + 3) + " fill=" + fill);
    }

    private ItemStack nestedBox(int id) {
        var box = ItemStack.of(Material.SHULKER_BOX);
        var meta = (BlockStateMeta) box.getItemMeta();
        var state = (ShulkerBox) meta.getBlockState();
        state.getInventory().setItem(4, ItemStack.of(Material.AMETHYST_SHARD, id + 3));
        meta.setBlockState(state);
        box.setItemMeta(meta);
        return box;
    }

    private void later(Runnable task) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                task.run();
            } catch (Throwable failure) {
                getLogger().log(java.util.logging.Level.SEVERE, "PAIRS FAIL " + phase, failure);
                Bukkit.shutdown();
            }
        }, 8);
    }

    private static void need(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
