// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

final class MenuLifecycle extends TransferScenario {
    MenuLifecycle(JavaPlugin plugin, Player builder, Player observer, World world, Location location, String phase) {
        super(plugin, builder, observer, world, location, phase);
    }

    private InventoryView work;
    private boolean armed, callback;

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

    @Override void start() {
        fill();
        builder.addAttachment(plugin, "sharecontrol.creative.drop", !phase.equals("nestedclose"));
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
}
