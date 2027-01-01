// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

final class MachineProduction extends TransferScenario {
    MachineProduction(JavaPlugin plugin, Player builder, Player observer, World world, Location location, String phase) {
        super(plugin, builder, observer, world, location, phase);
    }

    private Block block(int x, int y, int z, Material type) {
        var b = world.getBlockAt(x, y, z);
        b.setType(type, false);
        return b;
    }

    private Inventory inventory(int x, int y, int z) {
        return ((Container) world.getBlockAt(x, y, z).getState()).getInventory();
    }

    private int count(Inventory inv, Material material) {
        return inv.all(material).values().stream().mapToInt(ItemStack::getAmount).sum();
    }

    private boolean craftDenied, transferDenied, laterCraftAccepted;

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cancelCraft(CrafterCraftEvent event) {
        if (event.getBlock().getX() == 7) {
            craftDenied = true;
            event.setCancelled(true);
        }
        if (event.getBlock().getX() == 10) laterCraftAccepted = true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cancelOutput(InventoryMoveItemEvent event) {
        var to = event.getDestination().getLocation();
        if (to != null && to.getBlockX() == 10 && to.getBlockZ() == 11
            && event.getItem().getType() == Material.OAK_PLANKS) {
            transferDenied = true;
            event.setCancelled(true);
        }
    }

    @Override void start() {
        new DirectItemUse(this).start(this::startMachines);
    }

    private void startMachines() {
        // Negative Creative default, positive Survival explicit false, Creative explicit grant.
        for (int x : List.of(-5, -2, 1, 25, 19, 22, 7, 10)) {
            prepareLane(x);
            supplyLane(x);
        }
        later(40, this::pulse);
    }

    private void prepareLane(int x) {
        var chunk = world.getChunkAt(x >> 4, 12 >> 4);
        chunk.addPluginChunkTicket(plugin);
        check(chunk.isLoaded(), "loaded lane " + x);
        block(x, 93, 12, Material.BARREL);
        block(x, 92, 12, Material.HOPPER);
        var crafter = block(x, 91, 12, Material.CRAFTER);
        crafter.setBlockData(Bukkit.createBlockData("minecraft:crafter[orientation=north_up]"), false);
        block(x, 91, 11, Material.BARREL);
    }

    private void supplyLane(int x) {
        boolean direct = x == -2 || x == 25 || x == 22 || x == 7 || x == 10;
        boolean allowed = x > 0;
        Player actor = x == 1 || x == 25 ? observer : builder;
        var bag = inventory(x, direct ? 91 : 93, 12);
        check(!actor.isPermissionSet("sharecontrol.creative.container") &&
            !actor.hasPermission("sharecontrol.creative.container"), "unassigned permission");
        var log = ItemStack.of(Material.OAK_LOG);
        actor.getInventory().setItem(0, log.clone());
        if (!allowed) {
            check(actor.openInventory(bag) == null, "unassigned Creative denied");
            check(bag.isEmpty() && log.equals(actor.getInventory().getItem(0)), "no denied input");
        } else {
            var permission = actor.addAttachment(plugin, "sharecontrol.creative.container", actor == builder);
            var view = actor.openInventory(bag);
            check(view != null, "permitted input view");
            int raw = bag.getSize() + 27;
            var click = new InventoryClickEvent(view, InventoryType.SlotType.QUICKBAR, raw,
                ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY);
            // The public event controls this test's explicit transfer.
            if (click.callEvent()) {
                bag.setItem(0, actor.getInventory().getItem(0));
                actor.getInventory().setItem(0, null);
            }
            check(count(bag, Material.OAK_LOG) == 1 && count(actor.getInventory(), Material.OAK_LOG) == 0,
                "input transferred once");
            actor.closeInventory();
            permission.remove();
        }
        actor.getInventory().setItem(0, null);
    }

    private void pulse() {
        for (int x : List.of(-5, -2, 1, 25, 19, 22, 7, 10)) {
            int source = count(inventory(x, 93, 12), Material.OAK_LOG);
            int hopper = count(inventory(x, 92, 12), Material.OAK_LOG);
            int crafter = count(inventory(x, 91, 12), Material.OAK_LOG);
            plugin.getLogger().info("TRANSFER TRANSIT x=" + x + " source=" + source + " hopper=" + hopper + " crafter=" + crafter +
                " loaded=" + world.isChunkLoaded(x >> 4, 12 >> 4) + " builder=" + builder.getLocation() +
                " observer=" + observer.getLocation());
            check(source + hopper + crafter == (x > 0 ? 1 : 0), "transit " + x);
            check(crafter == (x > 0 ? 1 : 0), "crafter position " + x);
            if (x == 10) continue; // Isolate late cancellation from the first collection.
            world.getBlockAt(x, 91, 13).setType(Material.REDSTONE_BLOCK);
            plugin.getLogger().info("TRANSFER PULSE x=" + x + " powered=" + world.getBlockAt(x, 91, 12).isBlockIndirectlyPowered());
        }
        later(18, this::collect);
    }

    private void collect() {
        for (int x : List.of(-5, -2, 1, 25, 19, 22, 7, 10)) {
            int input = count(inventory(x, 93, 12), Material.OAK_LOG) +
                count(inventory(x, 92, 12), Material.OAK_LOG) + count(inventory(x, 91, 12), Material.OAK_LOG);
            var dest = inventory(x, 91, 11);
            plugin.getLogger().info("TRANSFER CRAFT x=" + x + " input=" + input + " output=" + count(dest, Material.OAK_PLANKS));
            if (x == 7 || x == 10) {
                check(dest.isEmpty() && input == 1, "neighbor veto balance " + x);
                continue;
            }
            check(input == 0 && count(dest, Material.OAK_PLANKS) == (x > 0 ? 4 : 0), "craft " + x);
            check(builder.openInventory(dest) == null, "Creative default cannot collect");
            if (x > 0) {
                var view = observer.openInventory(dest);
                check(view != null, "receiver permitted");
                observer.closeInventory();
            }
        }
        check(world.getEntitiesByClass(Item.class).isEmpty() &&
            count(observer.getInventory(), Material.OAK_PLANKS) == 0 &&
            count(builder.getInventory(), Material.OAK_PLANKS) == 0, "no hidden sources");
        collectBarrel(0);
    }

    private void collectBarrel(int index) {
        var lanes = List.of(1, 25, 19, 22);
        int received = count(observer.getInventory(), Material.OAK_PLANKS);
        if (index < lanes.size()) {
            int x = lanes.get(index);
            var barrel = world.getBlockAt(x, 91, 11);
            check(received == index * 4 && count(inventory(x, 91, 11), Material.OAK_PLANKS) == 4,
                "collection input " + x);
            check(observer.teleport(barrel.getLocation().add(.5, 0, -0.5)), "receiver by barrel");
            check(observer.breakBlock(barrel) && barrel.getType().isAir(), "Survival breaks output barrel");
            check(observer.teleport(barrel.getLocation().add(.5, 0, .5)), "receiver at drops");
            later(30, () -> {
                int after = count(observer.getInventory(), Material.OAK_PLANKS);
                plugin.getLogger().info("TRANSFER PICKUP x=" + x + " before=" + received + " after=" + after);
                check(after == received + 4 && observer.getItemOnCursor().isEmpty() &&
                    world.getEntitiesByClass(Item.class).isEmpty(), "native pickup balance " + x);
                collectBarrel(index + 1);
            });
            return;
        }

        plugin.getLogger().info("TRANSFER OUTCOME craft_veto=" + craftDenied + " received=" + received +
            " world=" + world.getEntitiesByClass(Item.class).size());
        check(craftDenied && !laterCraftAccepted && !transferDenied, "craft veto before late move control");
        check(received == 16 && count(observer.getInventory(), Material.OAK_PLANKS) == 16 &&
            count(builder.getInventory(), Material.OAK_PLANKS) == 0 &&
            world.getEntitiesByClass(Item.class).isEmpty(), "final balance");
        world.getBlockAt(10, 91, 13).setType(Material.REDSTONE_BLOCK);
        later(18, this::lateMove);
    }

    private void lateMove() {
        var items = world.getEntitiesByClass(Item.class);
        var input = inventory(10, 91, 12);
        var output = inventory(10, 91, 11);
        plugin.getLogger().info("TRANSFER LATE craft=" + laterCraftAccepted + " move_veto=" + transferDenied +
            " input=" + count(input, Material.OAK_LOG) + " stored=" + count(output, Material.OAK_PLANKS) +
            " drops=" + items.stream().map(item -> item.getItemStack() + " at " + item.getLocation()).toList());
        check(laterCraftAccepted && transferDenied && input.isEmpty() && output.isEmpty(), "late move spent input");
        check(items.size() == 1 && items.iterator().next().getItemStack().equals(ItemStack.of(Material.OAK_PLANKS, 4))
            && count(observer.getInventory(), Material.OAK_PLANKS) == 16 &&
            count(builder.getInventory(), Material.OAK_PLANKS) == 0, "late output accounted for separately");
        finish();
    }
}
