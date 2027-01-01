// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.DecoratedPot;
import org.bukkit.block.data.Levelled;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;

import static org.bukkit.event.Event.Result.*;

final class DirectItemUse extends TransferScenario {
    private PlayerInteractEvent interaction;
    private PlayerItemConsumeEvent consumption;

    DirectItemUse(JavaPlugin plugin, Player builder, Player observer, World world, Location location, String phase) {
        super(plugin, builder, observer, world, location, phase);
    }

    @Override void start() {
        var grants = observer.addAttachment(plugin);
        for (boolean bucket : new boolean[]{false, true}) {
            grants.setPermission("sharecontrol.production.item", !bucket);
            grants.setPermission("sharecontrol.production.bucket", bucket);
            use(Material.DECORATED_POT, bucket);
            use(Material.CAULDRON, bucket);
            drinkMilk(bucket);
        }
        observer.getInventory().setItemInMainHand(null);
        observer.removeAttachment(grants);
        finish();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observe(PlayerInteractEvent event) {
        if (event.getPlayer() == observer) interaction = event;
    }

    private void use(Material target, boolean bucket) {
        Block block = world.getBlockAt(5, 91, 2);
        block.setType(target, false);
        var hand = ItemStack.of(Material.WATER_BUCKET);
        observer.getInventory().setItemInMainHand(hand.clone());
        var handle = ((CraftPlayer) observer).getHandle();
        var pos = new BlockPos(block.getX(), block.getY(), block.getZ());
        interaction = null;
        handle.gameMode.useItemOn(handle, handle.level(), handle.getMainHandItem(), InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        check(interaction != null && block.equals(interaction.getClickedBlock()), "native interaction");
        boolean pot = target == Material.DECORATED_POT;
        boolean accepted = pot != bucket;
        var held = observer.getInventory().getItemInMainHand();
        String label = target + " item=" + !bucket + " bucket=" + bucket;
        plugin.getLogger().info("TRANSFER USE " + label + " block=" + interaction.useInteractedBlock()
            + " itemUse=" + interaction.useItemInHand() + " hand=" + held + " state=" + block.getBlockData());
        check(interaction.useInteractedBlock() == (accepted ? ALLOW : DENY), label + " block channel");
        check(interaction.useItemInHand() == (accepted && bucket ? DEFAULT : DENY), label + " item channel");
        if (!accepted) check(held.equals(hand), label + " retained bucket");
        if (pot) {
            var inv = ((DecoratedPot) block.getState()).getInventory();
            check(accepted ? held.isEmpty() && hand.equals(inv.getItem(0)) : inv.isEmpty(), label + " pot");
            plugin.getLogger().info("TRANSFER POT " + label + " slot=" + inv.getItem(0));
            inv.clear();
            if (accepted) {
                observer.setGameMode(GameMode.CREATIVE);
                check(observer.getGameMode() == GameMode.SURVIVAL, "item fallback refusal retains reservation");
            }
        } else if (accepted) {
            var level = (Levelled) block.getBlockData();
            check(block.getType() == Material.WATER_CAULDRON && level.getLevel() == level.getMaximumLevel()
                && held.equals(ItemStack.of(Material.BUCKET)), label + " full cauldron");
        } else {
            check(block.getType() == Material.CAULDRON, label + " empty cauldron");
        }
        block.setType(Material.AIR, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeMilk(PlayerItemConsumeEvent event) {
        if (event.getPlayer() == observer) consumption = event;
    }

    private void drinkMilk(boolean bucket) {
        consumption = null;
        observer.getInventory().setItemInMainHand(ItemStack.of(Material.MILK_BUCKET));
        observer.startUsingItem(EquipmentSlot.HAND);
        observer.completeUsingActiveItem();
        var held = observer.getInventory().getItemInMainHand();
        check(consumption != null && consumption.getItem().getType() == Material.MILK_BUCKET
            && consumption.isCancelled() != bucket, "milk consumption permission " + bucket);
        check(held.equals(ItemStack.of(bucket ? Material.BUCKET : Material.MILK_BUCKET)), "milk balance");
        plugin.getLogger().info("TRANSFER MILK bucket=" + bucket + " hand=" + held);
    }
}
