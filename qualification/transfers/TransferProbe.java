// SPDX-FileCopyrightText: 2026 ShareControl
 // SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

public final class TransferProbe extends JavaPlugin implements Listener {
    private final String phase = System.getProperty("transfer.phase");
    private Player builder, observer;
    private World world;
    private Location location;
    private InventoryView work;
    private boolean armed, callback;

    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        later(1100, () -> { throw new AssertionError("scenario timeout"); });
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void join(PlayerJoinEvent event) {
        var p = event.getPlayer();
        switch (p.getName()) {
            case "PlanEight" -> builder = p;
            case "ObserverNine" -> observer = p;
            default -> throw new AssertionError("unexpected player");
        }
        if (builder != null && observer != null) later(5, this::start);
    }

    private void start() {
        world = builder.getWorld();
        location = new Location(world, 2.5, 91, 1.5);
        for (int x = -6; x <= 26; x++) for (int z = -2; z <= 15; z++) {
            world.getBlockAt(x, 90, z).setType(Material.STONE, false);
        }
        check(builder.teleport(location) && observer.teleport(location.clone().add(2, 0, 0)), "positions");
        check(observer.getGameMode() == GameMode.SURVIVAL, "observer Survival");
        builder.setGameMode(GameMode.CREATIVE);
        later(5, () -> {
            check(builder.getGameMode() == GameMode.CREATIVE, "builder Creative");
            if (phase.equals("machines")) machines();
            else nested();
        });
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
        if (!phase.equals("machines")) return;
        if (event.getBlock().getX() == 7) {
            craftDenied = true;
            event.setCancelled(true);
        }
        if (event.getBlock().getX() == 10) laterCraftAccepted = true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cancelOutput(InventoryMoveItemEvent event) {
        var to = event.getDestination().getLocation();
        if (phase.equals("machines") && to != null && to.getBlockX() == 10 && to.getBlockZ() == 11
            && event.getItem().getType() == Material.OAK_PLANKS) {
            transferDenied = true;
            event.setCancelled(true);
        }
    }

    private void machines() {
        // Negative Creative default, positive Survival explicit false, Creative explicit grant.
        for (int x : List.of(-5, -2, 1, 25, 19, 22, 7, 10)) {
            prepareLane(x);
            supplyLane(x);
        }
        later(40, this::pulse);
    }

    private void prepareLane(int x) {
        var chunk = world.getChunkAt(x >> 4, 12 >> 4);
        chunk.addPluginChunkTicket(this);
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
            var permission = actor.addAttachment(this, "sharecontrol.creative.container", actor == builder);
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
            getLogger().info("TRANSFER TRANSIT x=" + x + " source=" + source + " hopper=" + hopper + " crafter=" + crafter +
                " loaded=" + world.isChunkLoaded(x >> 4, 12 >> 4) + " builder=" + builder.getLocation() +
                " observer=" + observer.getLocation());
            check(source + hopper + crafter == (x > 0 ? 1 : 0), "transit " + x);
            check(crafter == (x > 0 ? 1 : 0), "crafter position " + x);
            if (x == 10) continue; // Isolate late cancellation from the first collection.
            world.getBlockAt(x, 91, 13).setType(Material.REDSTONE_BLOCK);
            getLogger().info("TRANSFER PULSE x=" + x + " powered=" + world.getBlockAt(x, 91, 12).isBlockIndirectlyPowered());
        }
        later(18, this::collect);
    }

    private void collect() {
        for (int x : List.of(-5, -2, 1, 25, 19, 22, 7, 10)) {
            int input = count(inventory(x, 93, 12), Material.OAK_LOG) +
                count(inventory(x, 92, 12), Material.OAK_LOG) + count(inventory(x, 91, 12), Material.OAK_LOG);
            var dest = inventory(x, 91, 11);
            getLogger().info("TRANSFER CRAFT x=" + x + " input=" + input + " output=" + count(dest, Material.OAK_PLANKS));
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
                getLogger().info("TRANSFER PICKUP x=" + x + " before=" + received + " after=" + after);
                check(after == received + 4 && observer.getItemOnCursor().isEmpty() &&
                    world.getEntitiesByClass(Item.class).isEmpty(), "native pickup balance " + x);
                collectBarrel(index + 1);
            });
            return;
        }

        getLogger().info("TRANSFER OUTCOME craft_veto=" + craftDenied + " received=" + received +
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
        getLogger().info("TRANSFER LATE craft=" + laterCraftAccepted + " move_veto=" + transferDenied +
            " input=" + count(input, Material.OAK_LOG) + " stored=" + count(output, Material.OAK_PLANKS) +
            " drops=" + items.stream().map(item -> item.getItemStack() + " at " + item.getLocation()).toList());
        check(laterCraftAccepted && transferDenied && input.isEmpty() && output.isEmpty(), "late move spent input");
        check(items.size() == 1 && items.iterator().next().getItemStack().equals(ItemStack.of(Material.OAK_PLANKS, 4))
            && count(observer.getInventory(), Material.OAK_PLANKS) == 16 &&
            count(builder.getInventory(), Material.OAK_PLANKS) == 0, "late output accounted for separately");
        finish();
    }

    private void fill() {
        builder.getInventory().clear();
        for (int i = 0; i < 36; i++) builder.getInventory().setItem(i, ItemStack.of(Material.DIAMOND, 64));
    }

    private ItemStack[] queued() {
        var key = NamespacedKey.fromString("sharecontrol:profiles_death_items_creative");
        byte[] bytes = builder.getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
        return bytes == null ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(bytes);
    }

    private int total(Material type) {
        return java.util.stream.Stream.concat(Arrays.stream(builder.getInventory().getContents()), Arrays.stream(queued()))
            .filter(i -> i != null && i.getType() == type).mapToInt(ItemStack::getAmount).sum();
    }

    private void noDelivery() {
        for (var material : List.of(Material.DIAMOND, Material.APPLE, Material.BRICK, Material.LAPIS_LAZULI)) {
            check(!observer.getInventory().contains(material), "observer unchanged");
            check(world.getEntitiesByClass(Item.class).stream().noneMatch(i -> i.getItemStack().getType() == material),
                "no world item");
        }
    }

    private void nested() {
        fill();
        builder.addAttachment(this, "sharecontrol.creative.drop", !phase.equals("nestedclose"));
        if (!world.setGameRule(GameRules.KEEP_INVENTORY, false)
            || !Boolean.FALSE.equals(world.getGameRuleValue(GameRules.KEEP_INVENTORY))) {
            throw new IllegalStateException("Could not disable inventory retention");
        }

        work = MenuType.CRAFTING.builder().location(location).checkReachable(false).build(builder);
        work.open();
        check(builder.getOpenInventory() == work, "workbench opened");
        work.getTopInventory().setItem(1, ItemStack.of(Material.LAPIS_LAZULI, 11));
        work.getTopInventory().setItem(2, ItemStack.of(Material.LAPIS_LAZULI, 5));
        builder.setItemOnCursor(ItemStack.of(Material.APPLE, 3));
        if (phase.equals("nestedcancel")) {
            builder.setHealth(0);
            later(5, this::checkCancellation);
            return;
        }

        armed = true;
        if (phase.equals("nestedclose")) builder.closeInventory();
        else builder.setHealth(0);
        later(5, this::checkNestedResult);
    }

    private void checkCancellation() {
        check(!callback && !builder.isDead() && queued().length == 0, "cancelled death untouched");
        check(work.getTopInventory().contains(Material.LAPIS_LAZULI, 16) &&
            builder.getItemOnCursor().equals(ItemStack.of(Material.APPLE, 3)) &&
            total(Material.DIAMOND) == 2304, "cancelled balances");
        noDelivery();
        finish();
    }

    private void checkNestedResult() {
        check(callback, "nested callback");
        if (phase.equals("nestedclose") || phase.equals("nestedfail")) {
            checkInterference();
            return;
        }

        check(builder.isDead() && queued().length == 0, "accepted death");
        noDelivery();
        builder.spigot().respawn();
        later(6, () -> {
            check(!builder.isDead() && total(Material.DIAMOND) == 0 && total(Material.APPLE) == 0 &&
                total(Material.LAPIS_LAZULI) == 0, "no-keep clears once");
            noDelivery();
            finish();
        });
    }

    private void checkInterference() {
        check(!builder.isDead(), "failed clear prevents death");
        var data = builder.getPersistentDataContainer();
        var keys = data.getKeys().stream()
            .filter(k -> k.getKey().startsWith("profiles_death_items_unassigned/")).toList();
        check(keys.size() == 1, "preserved archive");
        var archived = ItemStack.deserializeItemsFromBytes(data.get(keys.getFirst(), PersistentDataType.BYTE_ARRAY));
        check(archived.length == 1 && archived[0].equals(ItemStack.of(Material.LAPIS_LAZULI, 11)),
            "failed input preserved exactly");
        if (phase.equals("nestedfail")) {
            check(work.getTopInventory().getItem(2).equals(ItemStack.of(Material.LAPIS_LAZULI, 5)) &&
                work.getTopInventory().contains(Material.BRICK, 2) &&
                builder.getItemOnCursor().equals(ItemStack.of(Material.APPLE, 3)), "other inputs unchanged");
            check(total(Material.APPLE) == 0 && total(Material.LAPIS_LAZULI) == 0 &&
                total(Material.DIAMOND) == 2304, "no added copies");
            noDelivery();
            finish();
            return;
        }
        check(total(Material.APPLE) == 3 && total(Material.LAPIS_LAZULI) == 5 &&
            total(Material.BRICK) == 2 && total(Material.DIAMOND) == 2304 && queued().length == 3,
            "remaining close inputs retained");
        noDelivery();
        var originalArchive = data.get(keys.getFirst(), PersistentDataType.BYTE_ARRAY).clone();
        builder.setGameMode(GameMode.SURVIVAL);
        later(5, () -> checkSurvival(data, keys.getFirst(), originalArchive));
    }

    private void checkSurvival(PersistentDataContainer data, NamespacedKey key, byte[] originalArchive) {
        check(builder.getGameMode() == GameMode.SURVIVAL && queued().length == 3, "Survival cannot claim");
        noDelivery();
        builder.setGameMode(GameMode.CREATIVE);
        later(5, () -> freeSlots(data, key, originalArchive));
    }

    private void freeSlots(PersistentDataContainer data, NamespacedKey key, byte[] originalArchive) {
        check(total(Material.DIAMOND) == 2304 && queued().length == 3, "full Creative");
        for (int i = 0; i < 3; i++) builder.getInventory().setItem(i, null);
        later(7, () -> checkReturn(data, key, originalArchive));
    }

    private void checkReturn(PersistentDataContainer data, NamespacedKey key, byte[] originalArchive) {
        check(queued().length == 0 && total(Material.APPLE) == 3 &&
            total(Material.BRICK) == 2 && total(Material.LAPIS_LAZULI) == 5 &&
            total(Material.DIAMOND) == 2112, "one live return after room");
        check(Arrays.equals(data.get(key, PersistentDataType.BYTE_ARRAY), originalArchive), "archive preserved");
        noDelivery();
        finish();
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void crafting(PrepareItemCraftEvent event) {
        if (!armed || event.getView().getPlayer() != builder) return;
        armed = false;
        callback = true;
        if (phase.equals("nestedfail") || phase.equals("nestedclose")) {
            event.getView().getTopInventory().setItem(1, ItemStack.of(Material.BRICK, 2));
        } else {
            builder.closeInventory();
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void death(PlayerDeathEvent event) {
        if (phase.equals("nestedcancel") && event.getEntity() == builder) event.setCancelled(true);
    }

    private void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(phase + " " + label);
    }

    private void finish() {
        getLogger().info("TRANSFER PASS " + phase);
        Bukkit.shutdown();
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
