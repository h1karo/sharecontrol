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
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.*;
import org.bukkit.permissions.PermissionAttachment;

import static org.bukkit.event.Event.Result.*;

final class DirectItemUse implements Listener {
    private final TransferScenario scenario;
    private final Player player;
    private PermissionAttachment grants;
    private PlayerInteractEvent interaction;
    private PlayerItemConsumeEvent consumption;
    private Item drop;
    private boolean reopened;
    private int delivered;

    DirectItemUse(TransferScenario scenario) {
        this.scenario = scenario;
        player = scenario.observer;
    }

    void start(Runnable next) {
        Bukkit.getPluginManager().registerEvents(this, scenario.plugin);
        grants = player.addAttachment(scenario.plugin);
        for (boolean bucket : new boolean[]{false, true}) {
            grants.setPermission("sharecontrol.production.item", !bucket);
            grants.setPermission("sharecontrol.production.bucket", bucket);
            use(Material.DECORATED_POT, bucket);
            use(Material.CAULDRON, bucket);
            drinkMilk(bucket);
        }
        player.getInventory().setItemInMainHand(null);
        scenario.later(2, () -> pickup(next));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observe(PlayerInteractEvent event) {
        if (event.getPlayer() == player) interaction = event;
    }

    private void use(Material target, boolean bucket) {
        Block block = scenario.world.getBlockAt(5, 91, 2);
        block.setType(target, false);
        var hand = ItemStack.of(Material.WATER_BUCKET);
        player.getInventory().setItemInMainHand(hand.clone());
        var handle = ((CraftPlayer) player).getHandle();
        var pos = new BlockPos(block.getX(), block.getY(), block.getZ());
        interaction = null;
        handle.gameMode.useItemOn(handle, handle.level(), handle.getMainHandItem(), InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        scenario.check(interaction != null && block.equals(interaction.getClickedBlock()), "native interaction");
        boolean pot = target == Material.DECORATED_POT;
        boolean accepted = pot != bucket;
        var held = player.getInventory().getItemInMainHand();
        String label = target + " item=" + !bucket + " bucket=" + bucket;
        scenario.plugin.getLogger().info("TRANSFER USE " + label + " block=" + interaction.useInteractedBlock()
            + " itemUse=" + interaction.useItemInHand() + " hand=" + held + " state=" + block.getBlockData());
        scenario.check(interaction.useInteractedBlock() == (accepted ? ALLOW : DENY), label + " block channel");
        scenario.check(interaction.useItemInHand() == (accepted && bucket ? DEFAULT : DENY), label + " item channel");
        if (!accepted) scenario.check(held.equals(hand), label + " retained bucket");
        if (pot) {
            var inv = ((DecoratedPot) block.getState()).getInventory();
            scenario.check(accepted ? held.isEmpty() && hand.equals(inv.getItem(0)) : inv.isEmpty(), label + " pot");
            scenario.plugin.getLogger().info("TRANSFER POT " + label + " slot=" + inv.getItem(0));
            inv.clear();
            if (accepted) {
                player.setGameMode(GameMode.CREATIVE);
                scenario.check(player.getGameMode() == GameMode.SURVIVAL, "item fallback refusal retains reservation");
            }
        } else if (accepted) {
            var level = (Levelled) block.getBlockData();
            scenario.check(block.getType() == Material.WATER_CAULDRON && level.getLevel() == level.getMaximumLevel()
                && held.equals(ItemStack.of(Material.BUCKET)), label + " full cauldron");
        } else {
            scenario.check(block.getType() == Material.CAULDRON, label + " empty cauldron");
        }
        block.setType(Material.AIR, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeMilk(PlayerItemConsumeEvent event) {
        if (event.getPlayer() == player) consumption = event;
    }

    private void drinkMilk(boolean bucket) {
        consumption = null;
        player.getInventory().setItemInMainHand(ItemStack.of(Material.MILK_BUCKET));
        player.startUsingItem(EquipmentSlot.HAND);
        player.completeUsingActiveItem();
        var held = player.getInventory().getItemInMainHand();
        scenario.check(consumption != null && consumption.getItem().getType() == Material.MILK_BUCKET
            && consumption.isCancelled() != bucket, "milk consumption permission " + bucket);
        scenario.check(held.equals(ItemStack.of(bucket ? Material.BUCKET : Material.MILK_BUCKET)), "milk balance");
        scenario.plugin.getLogger().info("TRANSFER MILK bucket=" + bucket + " hand=" + held);
    }

    private void pickup(Runnable next) {
        grants.setPermission("sharecontrol.creative.pickup", true);
        drop = scenario.world.dropItem(player.getLocation(), ItemStack.of(Material.AMETHYST_SHARD));
        drop.setVelocity(new org.bukkit.util.Vector());
        drop.setPickupDelay(0);
        scenario.later(10, () -> {
            scenario.check(reopened && player.getGameMode() == GameMode.CREATIVE, "pending pickup reopened");
            scenario.check(drop.isValid() && drop.getItemStack().equals(ItemStack.of(Material.AMETHYST_SHARD))
                && !player.getInventory().contains(Material.AMETHYST_SHARD) && delivered == 0, "pending item retained");
            scenario.plugin.getLogger().info("TRANSFER PENDING reopened=" + reopened + " retained=" + drop.getItemStack());
            drop.setPickupDelay(0);
            scenario.later(10, () -> finishPickup(next));
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void switchDuringPickup(EntityPickupItemEvent event) {
        if (event.getEntity() == player && event.getItem() == drop && !reopened) {
            player.setGameMode(GameMode.CREATIVE);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void reopen(EntityPickupItemEvent event) {
        if (event.getEntity() == player && event.getItem() == drop && !reopened && event.isCancelled()) {
            reopened = true;
            event.setCancelled(false);
            drop.setPickupDelay(100);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void accepted(EntityPickupItemEvent event) {
        if (event.getEntity() == player && event.getItem() == drop) delivered++;
    }

    private void finishPickup(Runnable next) {
        var items = player.getInventory().all(Material.AMETHYST_SHARD);
        scenario.check(delivered == 1 && !drop.isValid() && items.size() == 1
            && items.values().iterator().next().getAmount() == 1, "one ready pickup");
        scenario.plugin.getLogger().info("TRANSFER PROFILE reopened=" + reopened + " delivered=" + delivered);
        HandlerList.unregisterAll(this);
        player.removeAttachment(grants);
        player.setGameMode(GameMode.SURVIVAL);
        scenario.later(3, () -> {
            scenario.check(player.getGameMode() == GameMode.SURVIVAL
                && !player.getInventory().contains(Material.AMETHYST_SHARD), "Survival inventory restored");
            next.run();
        });
    }
}
