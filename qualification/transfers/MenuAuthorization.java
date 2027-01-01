// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.world.inventory.ContainerInput;
import org.bukkit.*;
import org.bukkit.block.Lectern;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.inventory.*;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

final class MenuAuthorization extends TransferScenario {
    private static final String CONTAINER = "sharecontrol.creative.container";
    private static final String DROP = "sharecontrol.creative.drop";
    private PermissionAttachment grants;
    private InventoryClickEvent lastClick;
    private boolean replaceRecipe;
    private InventoryView replacement;

    MenuAuthorization(JavaPlugin plugin, Player builder, Player observer, World world, Location location, String phase) {
        super(plugin, builder, observer, world, location, phase);
    }

    @Override void start() {
        var personal = builder.getOpenInventory();
        check(personal.getTopInventory().getType() == InventoryType.CRAFTING, "default menu without open event");
        builder.getInventory().clear();
        builder.getInventory().setItem(0, ItemStack.of(Material.OAK_LOG));
        pick(personal, 36, false);
        pick(personal, 1, false);
        pick(personal, 0, false);
        check(lastClick instanceof CraftItemEvent && builder.getItemOnCursor().equals(ItemStack.of(Material.OAK_PLANKS, 4)),
            "default crafting consumed one log");
        pick(personal, 36, false);
        check(builder.getItemOnCursor().isEmpty() && builder.getInventory().contains(Material.OAK_PLANKS, 4),
            "crafted output moved to inventory");

        grants = builder.addAttachment(plugin, CONTAINER, true);
        checkPersonalAccess(personal);
        checkSources();
        checkGrants();
        checkReplacement();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observe(InventoryClickEvent event) {
        if (event.getWhoClicked() == builder) lastClick = event;
    }

    private void pick(InventoryView view, int slot, boolean denied) {
        var handle = ((CraftPlayer) builder).getHandle();
        var menu = handle.containerMenu;
        lastClick = null;
        handle.connection.handleContainerClick(new ServerboundContainerClickPacket(
            menu.containerId, menu.getStateId(), (short) slot, (byte) 0, ContainerInput.PICKUP,
            new Int2ObjectOpenHashMap<HashedStack>(), HashedStack.EMPTY));
        check(lastClick != null && lastClick.getView() == view && lastClick.getRawSlot() == slot,
            "native click on expected view and slot " + slot);
        check(lastClick.isCancelled() == denied, "native click decision " + slot);
    }

    private InventoryView chest() {
        grants.setPermission(CONTAINER, true);
        var view = builder.openInventory(Bukkit.createInventory(null, 9));
        check(view != null && builder.getOpenInventory() == view, "granted container opened");
        return view;
    }

    private void checkPersonalAccess(InventoryView personal) {
        check(builder.getOpenInventory() == personal, "same default crafting view");
        grants.setPermission(DROP, false);
        var denied = new InventoryClickEvent(personal, InventoryType.SlotType.QUICKBAR, 36,
            ClickType.DROP, InventoryAction.DROP_ONE_SLOT);
        check(!denied.callEvent(), "default drop without grant denied");
        grants.setPermission(DROP, true);
        var allowed = new InventoryClickEvent(personal, InventoryType.SlotType.QUICKBAR, 36,
            ClickType.DROP, InventoryAction.DROP_ONE_SLOT);
        check(allowed.callEvent(), "default drop with grant allowed");
        var unknown = new InventoryClickEvent(personal, InventoryType.SlotType.QUICKBAR, 36,
            ClickType.LEFT, InventoryAction.UNKNOWN);
        check(!unknown.callEvent(), "default unknown action denied");
        check(builder.getOpenInventory() == personal &&
            personal.getItem(36).equals(ItemStack.of(Material.OAK_PLANKS, 4)), "same default window and slot");
        plugin.getLogger().info("MENU default CRAFTING slot=36 planks=4 drop=deny,allow unknown=deny");
    }

    @EventHandler
    public void replaceDuringRecipe(PlayerRecipeBookClickEvent event) {
        if (replaceRecipe && event.getPlayer() == builder) replacement = chest();
    }

    private void checkSources() {
        var key = NamespacedKey.minecraft("oak_planks");
        var work = MenuType.CRAFTING.builder().location(location).checkReachable(false).build(builder);
        work.open();
        check(builder.getOpenInventory() == work, "workbench opened");
        check(new PlayerRecipeBookClickEvent(builder, key, false).callEvent(), "recorded recipe allowed");
        replaceRecipe = true;
        check(!new PlayerRecipeBookClickEvent(builder, key, false).callEvent(), "closed recipe source denied");
        replaceRecipe = false;
        check(replacement != null && builder.getOpenInventory() == replacement, "recipe replacement intact");

        var block = world.getBlockAt(4, 91, 4);
        block.setType(Material.LECTERN);
        var lectern = (Lectern) block.getState();
        var button = new PlayerTakeLecternBookEvent(builder, (LecternInventory) lectern.getInventory(), lectern);
        check(!button.callEvent(), "lectern button without matching source denied");
    }

    // Dispatch the same lower slot with independent grants. Each refusal gets its own fresh view.
    private void checkGrants() {
        click(ClickType.DROP, InventoryAction.DROP_ONE_SLOT, true, true, true);
        click(ClickType.DROP, InventoryAction.DROP_ONE_SLOT, true, false, false);
        click(ClickType.DROP, InventoryAction.DROP_ONE_SLOT, false, true, false);
        click(ClickType.LEFT, InventoryAction.UNKNOWN, true, true, false);
        click(ClickType.UNKNOWN, InventoryAction.PICKUP_ALL, true, true, false);
        plugin.getLogger().info("MENU sources verified, container+drop=allow container-only=deny drop-only=deny unknown=deny");
    }

    private void click(ClickType type, InventoryAction action, boolean container, boolean drop, boolean allowed) {
        var view = chest();
        grants.setPermission(CONTAINER, container);
        grants.setPermission(DROP, drop);
        var event = new InventoryClickEvent(view, InventoryType.SlotType.QUICKBAR, 36, type, action);
        check(event.getClickedInventory() == view.getBottomInventory(), "bottom inventory");
        check(event.callEvent() == allowed, type + "/" + action + " container=" + container + " drop=" + drop);
    }

    private void checkReplacement() {
        var first = chest();
        pick(first, 36, false);
        pick(first, 36, false);
        grants.setPermission(CONTAINER, false);
        pick(first, 36, true);
        check(builder.getOpenInventory() == first, "first close deferred");
        var second = chest();
        check(second != first, "distinct replacement");
        int tick = Bukkit.getCurrentTick();
        later(1, () -> {
            check(Bukkit.getCurrentTick() == tick + 1 && builder.getOpenInventory() == second,
                "replacement survives deferred close");
            checkOverflow(second);
        });
    }

    private void checkOverflow(InventoryView view) {
        var bag = builder.getInventory();
        for (int i = 0; i < 36; i++) bag.setItem(i, ItemStack.of(Material.DIAMOND, 64));
        var top = view.getTopInventory();
        top.setItem(0, ItemStack.of(Material.BRICK, 7));
        builder.setItemOnCursor(ItemStack.of(Material.APPLE, 3));
        grants.setPermission(DROP, false);
        grants.setPermission(CONTAINER, false);
        int tick = Bukkit.getCurrentTick();
        pick(view, 36, true);
        check(builder.getOpenInventory() == view && Bukkit.getCurrentTick() == tick, "denied view still open");
        check(top.getItem(0).equals(ItemStack.of(Material.BRICK, 7)) &&
            bag.getItem(0).equals(ItemStack.of(Material.DIAMOND, 64)) &&
            builder.getItemOnCursor().equals(ItemStack.of(Material.APPLE, 3)) && queued().length == 0,
            "slots and cursor unchanged on denial");
        later(1, () -> {
            check(Bukkit.getCurrentTick() == tick + 1 && builder.getOpenInventory().getTopInventory().getType() == InventoryType.CRAFTING,
                "original closed next tick");
            check(top.getItem(0).equals(ItemStack.of(Material.BRICK, 7)) && builder.getItemOnCursor().isEmpty(),
                "shared contents retained and cursor cleared");
            check(Arrays.equals(queued(), new ItemStack[]{ItemStack.of(Material.APPLE, 3)}) &&
                !bag.contains(Material.APPLE), "exact cursor queued");
            bag.setItem(0, null);
            later(5, this::checkRecovery);
        });
    }

    private ItemStack[] queued() {
        var key = NamespacedKey.fromString("sharecontrol:profiles_death_items_creative");
        var bytes = builder.getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
        return bytes == null ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(bytes);
    }

    private void checkRecovery() {
        checkBalance();
        builder.getInventory().setItem(1, null);
        later(5, () -> {
            checkBalance();
            plugin.getLogger().info("MENU replacement=open original=closed delay=1 cursor=3 queued=3 returned=3 remaining=0");
            checkCrafter();
        });
    }

    private void checkBalance() {
        int apples = Arrays.stream(builder.getInventory().getContents())
            .filter(i -> i != null && i.getType() == Material.APPLE).mapToInt(ItemStack::getAmount).sum();
        check(apples == 3 && queued().length == 0 && builder.getItemOnCursor().isEmpty(), "one cursor return");
        check(!observer.getInventory().contains(Material.APPLE) && world.getEntitiesByClass(Item.class).stream()
            .noneMatch(i -> i.getItemStack().getType() == Material.APPLE), "no cursor delivery outside owner");
    }

    private void checkCrafter() {
        grants.setPermission(CONTAINER, true);
        var block = world.getBlockAt(5, 91, 4);
        block.setType(Material.CRAFTER);
        var view = MenuType.CRAFTER_3X3.builder().location(block.getLocation()).checkReachable(false).build(builder);
        view.open();
        later(1, () -> {
            check(builder.getOpenInventory() == view, "authorized crafter survives sweep");
            grants.setPermission(CONTAINER, false);
            later(1, () -> {
                check(builder.getOpenInventory() != view, "revoked crafter closed");
                plugin.getLogger().info("MENU crafter granted=open revoked=closed");
                finish();
            });
        });
    }
}
