// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;

final class PendingPickup extends TransferScenario {
    private PermissionAttachment grants;
    private Item drop;
    private boolean reopened;
    private int delivered;

    PendingPickup(JavaPlugin plugin, Player builder, Player observer, World world, Location location, String phase) {
        super(plugin, builder, observer, world, location, phase);
    }

    @Override void start() {
        grants = observer.addAttachment(plugin);
        grants.setPermission("sharecontrol.creative.pickup", true);
        drop = world.dropItem(observer.getLocation(), ItemStack.of(Material.AMETHYST_SHARD));
        drop.setVelocity(new org.bukkit.util.Vector());
        drop.setPickupDelay(0);
        later(10, () -> {
            check(reopened && observer.getGameMode() == GameMode.CREATIVE, "pending pickup reopened");
            check(drop.isValid() && drop.getItemStack().equals(ItemStack.of(Material.AMETHYST_SHARD))
                && !observer.getInventory().contains(Material.AMETHYST_SHARD) && delivered == 0, "pending item retained");
            plugin.getLogger().info("TRANSFER PENDING reopened=" + reopened + " retained=" + drop.getItemStack());
            drop.setPickupDelay(0);
            later(10, this::finishPickup);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void switchDuringPickup(EntityPickupItemEvent event) {
        if (event.getEntity() == observer && event.getItem() == drop && !reopened) {
            observer.setGameMode(GameMode.CREATIVE);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void reopen(EntityPickupItemEvent event) {
        if (event.getEntity() == observer && event.getItem() == drop && !reopened && event.isCancelled()) {
            reopened = true;
            event.setCancelled(false);
            drop.setPickupDelay(100);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void accepted(EntityPickupItemEvent event) {
        if (event.getEntity() == observer && event.getItem() == drop) delivered++;
    }

    private void finishPickup() {
        var items = observer.getInventory().all(Material.AMETHYST_SHARD);
        check(delivered == 1 && !drop.isValid() && items.size() == 1
            && items.values().iterator().next().getAmount() == 1, "one ready pickup");
        plugin.getLogger().info("TRANSFER PROFILE reopened=" + reopened + " delivered=" + delivered);
        HandlerList.unregisterAll(this);
        observer.removeAttachment(grants);
        observer.setGameMode(GameMode.SURVIVAL);
        later(3, () -> {
            check(observer.getGameMode() == GameMode.SURVIVAL
                && !observer.getInventory().contains(Material.AMETHYST_SHARD), "Survival inventory restored");
            finish();
        });
    }
}
