// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

final class SyntheticPlacement extends BedFixture {
    private final Runnable next;

    SyntheticPlacement(JavaPlugin plugin, Player player, World world, Runnable next) {
        super(plugin, player, world);
        this.next = next;
    }

    private Block foot, head, support;
    private byte[][] originalMarks;

    void start() {
        // Adjacent halves straddle the x=15/16 chunk boundary.
        foot = world.getBlockAt(15, 91, 4);
        head = world.getBlockAt(16, 91, 4);
        support = foot.getRelative(BlockFace.DOWN);
        for (var b : List.of(foot, head)) {
            b.getChunk().addPluginChunkTicket(plugin);
            b.setType(Material.AIR, false);
            var base = b.getRelative(BlockFace.DOWN);
            base.setType(Material.STONE, false);
            markSupport(base);
        }
        world.getBlockAt(14, 90, 3).setType(Material.STONE, false);
        check(player.teleport(new Location(world, 14.5, 91, 3.5)), "nearby player");
        originalMarks = marks();
        check(originalMarks[0] != null && originalMarks[1] != null &&
            originalMarks[2] == null && originalMarks[3] == null, "original support and target marks");
        plugin.getLogger().info("BED MARKS before=" + Arrays.deepToString(originalMarks));
        attempt(true);
    }

    private void attempt(boolean remainder) {
        var inv = player.getInventory();
        inv.clear();
        var bed = ItemStack.of(Material.WHITE_BED);
        if (remainder) bed.editMeta(meta -> meta.setUseRemainder(ItemStack.of(Material.DIAMOND)));
        inv.setItemInMainHand(bed);
        var held = inv.getItemInMainHand();
        var expected = held.clone();
        check(held.getItemMeta().hasUseRemainder() == remainder, "use remainder setup");
        var interaction = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, held, support,
            BlockFace.UP, EquipmentSlot.HAND);
        interaction.callEvent();
        check(interaction.useItemInHand() != Event.Result.DENY, "interaction allowed");
        var previous = List.of(foot.getState(), head.getState());
        for (var block : List.of(foot, head)) {
            var data = (Bed) Material.WHITE_BED.createBlockData();
            data.setFacing(BlockFace.EAST);
            data.setPart(block == foot ? Bed.Part.FOOT : Bed.Part.HEAD);
            block.setBlockData(data, false);
        }
        var placement = new BlockMultiPlaceEvent(previous, support, held, player, true, EquipmentSlot.HAND);
        boolean accepted = placement.callEvent();
        plugin.getLogger().info("BED EVENT remainder=" + remainder + " accepted=" + accepted +
            " cancelled=" + placement.isCancelled() + " hand=" + inv.getItemInMainHand() +
            " targets=" + foot.getType() + "/" + head.getType());
        check(accepted != remainder && placement.isCancelled() == remainder, "placement verdict");
        check(expected.equals(inv.getItemInMainHand()) && !inv.contains(Material.DIAMOND), "event left inventory unchanged");
        // Apply the fixture's simulated consequences only after the event verdict.
        if (!accepted) {
            simulateRollback(previous, inv, expected);
        } else {
            simulateDebit(inv);
        }
    }

    private void simulateRollback(List<org.bukkit.block.BlockState> previous, PlayerInventory inv, ItemStack expected) {
        previous.forEach(state -> state.update(true, false));
        plugin.getLogger().info("BED FIXTURE restored both blocks after veto");
        later(5, () -> {
            check(foot.getType().isAir() && head.getType().isAir(), "veto restored both blocks");
            check(expected.equals(inv.getItemInMainHand()) && !inv.contains(Material.DIAMOND), "modified bed retained, no diamond");
            plugin.getLogger().info("BED MARKS veto=" + Arrays.deepToString(marks()) + " hand=" + inv.getItemInMainHand());
            check(Arrays.deepEquals(originalMarks, marks()), "veto preserved both target and support marks");
            check(world.getEntitiesByClass(Item.class).isEmpty(), "no dropped items");
            attempt(false);
        });
    }

    private void simulateDebit(PlayerInventory inv) {
        inv.setItemInMainHand(null);
        plugin.getLogger().info("BED FIXTURE consumed one ordinary bed after acceptance");
        later(5, () -> {
            check(foot.getType() == Material.WHITE_BED && head.getType() == Material.WHITE_BED, "complete cross-chunk bed");
            check(inv.getItemInMainHand().isEmpty() && !inv.contains(Material.DIAMOND), "one bed consumed");
            plugin.getLogger().info("BED MARKS accepted=" + Arrays.deepToString(marks()) + " hand=" + inv.getItemInMainHand());
            check(Arrays.deepEquals(originalMarks, marks()), "ordinary placement leaves target unmarked and supports intact");
            check(world.getEntitiesByClass(Item.class).isEmpty(), "no dropped items");
            plugin.getLogger().info("BED PASS veto and ordinary cross-chunk placement");
            next.run();
        });
    }

    private byte[][] marks() {
        return new byte[][] {mark(foot.getRelative(BlockFace.DOWN)), mark(head.getRelative(BlockFace.DOWN)),
            mark(foot), mark(head)};
    }
}
