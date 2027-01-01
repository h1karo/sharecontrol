// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;

abstract class NativeBedUse extends BedFixture implements Listener {
    NativeBedUse(JavaPlugin plugin, Player player, World world) {
        super(plugin, player, world);
    }

    Block nativeFoot;
    Block nativeHead;
    private int nativeEvents;

    @EventHandler(priority = EventPriority.MONITOR)
    public void observePlacement(BlockMultiPlaceEvent event) {
        if (nativeFoot != null && event.getBlock().equals(nativeFoot)) {
            nativeEvents++;
            plugin.getLogger().info("BED NATIVE event=" + nativeEvents + " cancelled=" + event.isCancelled());
        }
    }

    final void useBed(ItemStack stack) {
        player.getInventory().setItemInMainHand(stack);
        var handle = ((CraftPlayer) player).getHandle();
        handle.setYRot(-90f);
        var base = new BlockPos(nativeFoot.getX(), nativeFoot.getY() - 1, nativeFoot.getZ());
        int before = nativeEvents;
        handle.gameMode.useItemOn(handle, handle.level(), handle.getMainHandItem(), InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(base), Direction.UP, base, false));
        check(nativeEvents == before + 1, "server dispatched a bed placement");
    }

    final void checkPair() {
        check(nativeFoot.getBlockData() instanceof Bed a && nativeHead.getBlockData() instanceof Bed b &&
            a.getPart() == Bed.Part.FOOT && b.getPart() == Bed.Part.HEAD &&
            a.getFacing() == BlockFace.EAST && b.getFacing() == BlockFace.EAST, "complete east-facing bed");
    }
}
