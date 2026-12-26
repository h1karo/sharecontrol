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
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class BedProbe extends JavaPlugin implements Listener {
    private Player player;
    private World world;
    private Block foot, head, support;
    private byte[][] originalMarks;

    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        later(800, () -> { throw new AssertionError("bed scenario timeout"); });
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void join(PlayerJoinEvent event) {
        check(event.getPlayer().getName().equals("PlanEight"), "expected player");
        player = event.getPlayer();
        later(5, this::start);
    }

    private void start() {
        check(player.getGameMode() == GameMode.SURVIVAL, "Survival player");
        world = player.getWorld();
        // Adjacent halves straddle the x=15/16 chunk boundary.
        foot = world.getBlockAt(15, 91, 4);
        head = world.getBlockAt(16, 91, 4);
        support = foot.getRelative(BlockFace.DOWN);
        for (var b : List.of(foot, head)) {
            b.getChunk().addPluginChunkTicket(this);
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
        getLogger().info("BED MARKS before=" + Arrays.deepToString(originalMarks));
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
        getLogger().info("BED EVENT remainder=" + remainder + " accepted=" + accepted +
            " cancelled=" + placement.isCancelled() + " hand=" + inv.getItemInMainHand() +
            " targets=" + foot.getType() + "/" + head.getType());
        check(accepted != remainder && placement.isCancelled() == remainder, "placement verdict");
        check(expected.equals(inv.getItemInMainHand()) && !inv.contains(Material.DIAMOND), "event left inventory unchanged");
        // Apply the fixture's simulated consequences only after the event verdict.
        if (!accepted) {
            previous.forEach(state -> state.update(true, false));
            getLogger().info("BED FIXTURE restored both blocks after veto");
            later(5, () -> {
                check(foot.getType().isAir() && head.getType().isAir(), "veto restored both blocks");
                check(expected.equals(inv.getItemInMainHand()) && !inv.contains(Material.DIAMOND), "modified bed retained, no diamond");
                getLogger().info("BED MARKS veto=" + Arrays.deepToString(marks()) + " hand=" + inv.getItemInMainHand());
                check(Arrays.deepEquals(originalMarks, marks()), "veto preserved both target and support marks");
                check(world.getEntitiesByClass(Item.class).isEmpty(), "no dropped items");
                attempt(false);
            });
        } else {
            inv.setItemInMainHand(null);
            getLogger().info("BED FIXTURE consumed one ordinary bed after acceptance");
            later(5, () -> {
                check(foot.getType() == Material.WHITE_BED && head.getType() == Material.WHITE_BED, "complete cross-chunk bed");
                check(inv.getItemInMainHand().isEmpty() && !inv.contains(Material.DIAMOND), "one bed consumed");
                getLogger().info("BED MARKS accepted=" + Arrays.deepToString(marks()) + " hand=" + inv.getItemInMainHand());
                check(Arrays.deepEquals(originalMarks, marks()), "ordinary placement leaves target unmarked and supports intact");
                check(world.getEntitiesByClass(Item.class).isEmpty(), "no dropped items");
                getLogger().info("BED PASS veto and ordinary cross-chunk placement");
                Bukkit.shutdown();
            });
        }
    }

    private byte[][] marks() {
        return new byte[][] {mark(foot.getRelative(BlockFace.DOWN)), mark(head.getRelative(BlockFace.DOWN)),
            mark(foot), mark(head)};
    }

    private byte[] mark(Block block) {
        var key = new NamespacedKey(Bukkit.getPluginManager().getPlugin("ShareControl"),
            "block_mark_" + block.getX() + "_" + block.getY() + "_" + block.getZ());
        return block.getChunk().getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
    }

    private void markSupport(Block block) {
        var key = new NamespacedKey(Bukkit.getPluginManager().getPlugin("ShareControl"),
            "block_mark_" + block.getX() + "_" + block.getY() + "_" + block.getZ());
        var name = "stone".getBytes(StandardCharsets.UTF_8);
        var bytes = ByteBuffer.allocate(64).putInt(0x5343424D).putInt(1)
            .putShort((short) name.length).put(name).putLong(15).putLong(10);
        block.getChunk().getPersistentDataContainer().set(key, PersistentDataType.BYTE_ARRAY,
            Arrays.copyOf(bytes.array(), bytes.position()));
    }

    private void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private void later(int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try { action.run(); } catch (Throwable problem) {
                problem.printStackTrace();
                Bukkit.shutdown();
            }
        }, ticks);
    }
}