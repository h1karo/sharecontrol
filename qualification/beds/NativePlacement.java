// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

final class NativePlacement extends NativeBedUse {
    private final Runnable next;

    NativePlacement(JavaPlugin plugin, Player player, World world, Runnable next) {
        super(plugin, player, world);
        this.next = next;
    }

    void start() {
        nativeSurvival(true);
    }

    private void nativeSurvival(boolean remainder) {
        nativeFoot = world.getBlockAt(15, 91, 2);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) {
            var base = block.getRelative(BlockFace.DOWN);
            base.setType(Material.STONE, false);
            markSupport(base);
        }
        var left = mark(nativeFoot.getRelative(BlockFace.DOWN));
        var right = mark(nativeHead.getRelative(BlockFace.DOWN));
        var bed = ItemStack.of(Material.WHITE_BED);
        if (remainder) bed.editMeta(meta -> meta.setUseRemainder(ItemStack.of(Material.DIAMOND)));
        var expected = bed.clone();
        useBed(bed);
        if (!remainder) checkBedUse(Event.Result.DENY);
        later(20, () -> {
            var inv = player.getInventory();
            check(!inv.contains(Material.DIAMOND) && world.getEntitiesByClass(Item.class).isEmpty(), "no remainder reward");
            check(mark(nativeFoot) == null && mark(nativeHead) == null, "native targets unmarked");
            check(Arrays.equals(left, mark(nativeFoot.getRelative(BlockFace.DOWN))) &&
                Arrays.equals(right, mark(nativeHead.getRelative(BlockFace.DOWN))), "support records preserved");
            if (remainder) {
                check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "native veto leaves air");
                check(expected.equals(inv.getItemInMainHand()), "native veto retains exact item");
                nativeSurvival(false);
            } else {
                check(inv.getItemInMainHand().isEmpty(), "native debit consumes one bed");
                checkPair();
                checkBedUse(Event.Result.DEFAULT);
                conflictingSwitch();
            }
        });
    }

    private void checkBedUse(Event.Result expected) {
        var use = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, nativeHead,
            BlockFace.UP, EquipmentSlot.HAND);
        use.setUseInteractedBlock(Event.Result.DEFAULT);
        use.callEvent();
        check(use.useInteractedBlock() == expected, "unmarked bed interaction " + expected);
    }

    private boolean switching;
    private boolean substitute;
    @EventHandler(priority = EventPriority.NORMAL)
    public void requestSwitch(BlockMultiPlaceEvent event) {
        if (switching && event.getBlock().equals(nativeFoot)) {
            switching = false;
            player.setGameMode(GameMode.CREATIVE);
        }
    }

    private void conflictingSwitch() {
        nativeFoot = world.getBlockAt(15, 91, 6);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        switching = true;
        useBed(ItemStack.of(Material.WHITE_BED));
        check(!switching && player.getGameMode() == GameMode.SURVIVAL, "reserved profile blocks switch");
        later(5, () -> {
            check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "conflicting placement veto");
            check(mark(nativeFoot) == null && mark(nativeHead) == null, "veto leaves no marks");
            check(player.getInventory().getItemInMainHand().equals(ItemStack.of(Material.WHITE_BED)), "no debit on veto");
            plugin.getLogger().info("BED PASS pending use and conflicting mode switch");
            detachedRollback();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void replaceHand(PlayerInteractEvent event) {
        if (substitute && nativeFoot.getRelative(BlockFace.DOWN).equals(event.getClickedBlock())) {
            substitute = false;
            player.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND, 2));
        }
    }

    private void detachedRollback() {
        substitute = true;
        useBed(ItemStack.of(Material.WHITE_BED));
        checkPair();
        var inv = player.getInventory();
        check(!substitute && inv.getItemInMainHand().equals(ItemStack.of(Material.DIAMOND)), "native debit on replacement");
        nativeHead.setType(Material.STONE, false);
        markSupport(nativeHead);
        var replacement = mark(nativeHead);
        later(45, () -> {
            check(nativeFoot.getType().isAir() && mark(nativeFoot) == null, "rollback restored original foot");
            check(nativeHead.getType() == Material.STONE && Arrays.equals(replacement, mark(nativeHead)), "new head retained");
            var items = Arrays.stream(inv.getContents()).filter(item -> item != null && !item.isEmpty()).toList();
            check(items.equals(List.of(ItemStack.of(Material.DIAMOND, 2))), "exactly one matching refund after retries");
            check(world.getEntitiesByClass(Item.class).isEmpty(), "refund never dropped");
            check(player.getPersistentDataContainer().getKeys().stream().noneMatch(key -> key.getKey().startsWith("bed_refund_")),
                "no outstanding player debit, due or receipt");
            check(plugin.getServer().getWorlds().getFirst().getPersistentDataContainer().getKeys().stream()
                .noneMatch(key -> key.toString().startsWith("sharecontrol:bed_refund_rollback_")),
                "no outstanding primary world rollback");
            plugin.getLogger().info("BED PASS detached debit and one refund with replacement head");
            inv.clear();
            next.run();
        });
    }
}
