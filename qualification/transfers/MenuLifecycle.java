// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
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
    private boolean armed, callback, closing, closedDuringPrepare;
    private boolean keep, cancel, nested;
    private PlayerDeathEvent death;
    private int respawns, drops, orbs;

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
        check(observer.getGameMode() == GameMode.SURVIVAL && observer.getInventory().isEmpty()
            && observer.getItemOnCursor().isEmpty() && observer.calculateTotalExperiencePoints() == 0,
            "Survival observer unchanged");
        check(drops == 0 && orbs == 0 && world.getEntitiesByClass(Item.class).isEmpty()
            && world.getEntitiesByClass(ExperienceOrb.class).isEmpty(), "no item or XP release");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void spawn(EntitySpawnEvent event) {
        if (event.getLocation().getWorld() != world) return;
        if (event.getEntity() instanceof Item) drops++;
        if (event.getEntity() instanceof ExperienceOrb) orbs++;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent event) {
        if (event.getPlayer() == builder) respawns++;
    }

    @Override void start() {
        fill();
        builder.addAttachment(plugin, "sharecontrol.creative.drop", !phase.equals("nestedclose"));
        keep = phase.startsWith("keep");
        cancel = phase.equals("nestedcancel") || phase.equals("keepcancel");
        nested = phase.equals("nested") || phase.equals("keepnested");
        check(world.setGameRule(GameRules.KEEP_INVENTORY, keep)
            && Boolean.valueOf(keep).equals(world.getGameRuleValue(GameRules.KEEP_INVENTORY)), "inventory rule");
        builder.setLevel(12);
        noDelivery();

        work = MenuType.CRAFTING.builder().location(location).checkReachable(false).build(builder);
        work.open();
        check(builder.getOpenInventory() == work, "workbench opened");
        work.getTopInventory().setItem(1, ItemStack.of(Material.LAPIS_LAZULI, 11));
        work.getTopInventory().setItem(2, ItemStack.of(Material.LAPIS_LAZULI, 5));
        builder.setItemOnCursor(ItemStack.of(Material.APPLE, 3));
        checkInputs("open");
        if (phase.equals("keepnestedfail")) {
            builder.getInventory().clear();
            check(builder.getInventory().isEmpty(), "room for all temporary inputs");
            nested = true;
        }
        armed = nested || phase.equals("nestedclose") || phase.equals("nestedfail");
        if (phase.equals("nestedclose")) builder.closeInventory();
        else builder.setHealth(0);
        later(5, this::checkResult);
    }

    private void checkInputs(String stage) {
        check(builder.getOpenInventory() == work && work.getTopInventory().getItem(1).equals(ItemStack.of(Material.LAPIS_LAZULI, 11))
            && work.getTopInventory().getItem(2).equals(ItemStack.of(Material.LAPIS_LAZULI, 5))
            && builder.getItemOnCursor().equals(ItemStack.of(Material.APPLE, 3)), "intact inputs");
        checkExperience(stage, 12);
        checkBalance("open", 2304, false, false);
    }

    private void checkExperience(String stage, int expectedLevel) {
        int level = builder.getLevel();
        float progress = builder.getExp();
        check(level == expectedLevel && progress == 0.0f, stage + " builder XP expected level=" + expectedLevel
            + " progress=0.0, got level=" + level + " progress=" + progress);
    }

    private void checkResult() {
        plugin.getLogger().info("TRANSFER DEATH " + phase + " keep=" + keep + " callback=" + callback
            + " nestedClose=" + closedDuringPrepare + " dead=" + builder.isDead() + " cancelled=" + (death == null ? "none" : death.isCancelled())
            + " drops=" + drops + " orbs=" + orbs + " observerXP=" + observer.calculateTotalExperiencePoints());
        if (phase.equals("keepnestedfail")) {
            var drop = checkFailedNestedRetention("settled");
            later(4, () -> {
                check(drop.equals(checkFailedNestedRetention("rechecked")), "same replacement entity");
                finish();
            });
            return;
        }
        if (phase.equals("nestedclose") || phase.equals("nestedfail")) {
            check(callback, "nested callback");
            checkInterference();
            return;
        }

        check(death != null && death.getKeepInventory() == keep && death.isCancelled() == cancel
            && callback == nested && closedDuringPrepare == nested && respawns == 0, "death outcome");
        noDelivery();
        if (cancel) {
            check(!builder.isDead(), "cancelled death");
            checkInputs("cancelled");
            finish();
            return;
        }

        check(builder.isDead() && death.getDroppedExp() == 0 && death.getDrops().isEmpty(), "accepted death");
        check(work.getTopInventory().isEmpty() && builder.getItemOnCursor().isEmpty(), "menu drained");
        checkBalance("dead", keep ? 2304 : 0, keep, false);
        builder.spigot().respawn();
        later(6, this::afterRespawn);
    }

    private void afterRespawn() {
        check(respawns == 1 && !builder.isDead() && builder.getGameMode() == GameMode.CREATIVE, "Creative respawn");
        checkBalance("respawn", keep ? 2304 : 0, keep, false);
        checkExperience("respawn", keep ? 12 : 0);
        if (keep) {
            for (int i = 0; i < 3; i++) builder.getInventory().setItem(i, null);
        }
        later(7, this::checkRecovery);
    }

    private void checkRecovery() {
        checkBalance("settled", keep ? 2112 : 0, false, keep);
        checkExperience("settled", keep ? 12 : 0);
        // A real slot change gives any remaining queue another chance to pay out.
        var previous = builder.getInventory().getItem(8);
        builder.getInventory().setItem(8, ItemStack.of(Material.STONE));
        later(2, () -> {
            check(ItemStack.of(Material.STONE).equals(builder.getInventory().getItem(8)), "control slot");
            builder.getInventory().setItem(8, previous);
            later(7, () -> {
                checkBalance("rechecked", keep ? 2112 : 0, false, keep);
                checkExperience("rechecked", keep ? 12 : 0);
                finish();
            });
        });
    }

    private void checkBalance(String stage, int diamonds, boolean pending, boolean returned) {
        var queue = queued();
        var live = new EnumMap<Material, Integer>(Material.class);
        for (var item : builder.getInventory().getContents()) {
            if (item != null && !item.isEmpty()) live.merge(item.getType(), item.getAmount(), Integer::sum);
        }
        var keys = builder.getPersistentDataContainer().getKeys().stream()
            .filter(key -> key.toString().startsWith("sharecontrol:profiles_death_items_")).toList();
        plugin.getLogger().info("TRANSFER BALANCE " + stage + " live=" + live + " queue=" + Arrays.toString(queue)
            + " keys=" + keys + " level=" + builder.getLevel() + " respawns=" + respawns
            + " drops=" + drops + " orbs=" + orbs + " observerEmpty=" + observer.getInventory().isEmpty());
        var expected = new EnumMap<Material, Integer>(Material.class);
        if (diamonds > 0) expected.put(Material.DIAMOND, diamonds);
        if (returned) {
            expected.put(Material.APPLE, 3);
            expected.put(Material.LAPIS_LAZULI, 16);
        }
        check(live.equals(expected), stage + " inventory");
        check(pending ? keys.size() == 1 && queue.length == 3 && Arrays.asList(queue).containsAll(List.of(
            ItemStack.of(Material.APPLE, 3), ItemStack.of(Material.LAPIS_LAZULI, 11), ItemStack.of(Material.LAPIS_LAZULI, 5)))
            : keys.isEmpty(), stage + " recovery entries");
        if (death != null && !cancel) {
            check(builder.getItemOnCursor().isEmpty() && builder.getOpenInventory().getTopInventory().isEmpty(),
                stage + " no temporary copies");
        }
        noDelivery();
    }

    private UUID checkFailedNestedRetention(String stage) {
        check(callback && closedDuringPrepare && builder.getOpenInventory() != work, "recursive close");
        check(death != null && death.getKeepInventory() && death.isCancelled() && !builder.isDead()
            && respawns == 0, "failed retention cancelled death");
        var data = builder.getPersistentDataContainer();
        var keys = data.getKeys().stream()
            .filter(key -> key.getKey().startsWith("profiles_death_items_")).toList();
        check(keys.size() == 1 && keys.getFirst().getKey().startsWith("profiles_death_items_unassigned/"),
            "only a manual archive");
        var archived = ItemStack.deserializeItemsFromBytes(data.get(keys.getFirst(), PersistentDataType.BYTE_ARRAY));
        var items = world.getEntitiesByClass(Item.class);
        plugin.getLogger().info("TRANSFER FAILED RETENTION " + stage + " archive=" + Arrays.toString(archived)
            + " queue=" + Arrays.toString(queued()) + " grid=" + Arrays.toString(work.getTopInventory().getContents())
            + " builder=" + Arrays.toString(builder.getInventory().getContents()) + " cursor=" + builder.getItemOnCursor()
            + " observer=" + Arrays.toString(observer.getInventory().getContents()) + " cursor=" + observer.getItemOnCursor()
            + " drops=" + items.stream().map(i -> i.getUniqueId() + " " + i.getItemStack() + " at " + i.getLocation()).toList());
        check(archived.length == 2 && Arrays.asList(archived).containsAll(List.of(
            ItemStack.of(Material.APPLE, 3), ItemStack.of(Material.LAPIS_LAZULI, 11))), "cleared inputs archived once");
        check(builder.getInventory().isEmpty() && builder.getItemOnCursor().isEmpty()
            && work.getTopInventory().isEmpty() && queued().length == 0, "no live or queued copies");
        check(observer.getGameMode() == GameMode.SURVIVAL && observer.getInventory().isEmpty()
            && observer.getItemOnCursor().isEmpty() && observer.calculateTotalExperiencePoints() == 0,
            "Survival observer unchanged");
        checkExperience(stage, 12);
        check(orbs == 0 && world.getEntitiesByClass(ExperienceOrb.class).isEmpty(), "no XP release");
        check(drops == 1 && items.size() == 1, "one native menu drop");
        var drop = items.iterator().next();
        check(drop.getItemStack().equals(ItemStack.of(Material.BRICK, 2))
            && drop.getLocation().distanceSquared(location) <= 36, "only the replacement dropped near the workbench");
        return drop.getUniqueId();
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
            var grid = Arrays.stream(work.getTopInventory().getContents())
                .filter(item -> item != null && !item.isEmpty()).toList();
            plugin.getLogger().info("TRANSFER FAILED CLEAR grid=" + grid + " cursor=" + builder.getItemOnCursor()
                + " archive=" + Arrays.toString(archived) + " queue=" + Arrays.toString(queued())
                + " liveBricks=" + total(Material.BRICK));
            check(death != null && death.isCancelled() && respawns == 0, "failed clear cancelled death");
            check(builder.getOpenInventory() == work && grid.size() == 2
                && ItemStack.of(Material.BRICK, 2).equals(work.getTopInventory().getItem(1))
                && ItemStack.of(Material.LAPIS_LAZULI, 5).equals(work.getTopInventory().getItem(2))
                && builder.getItemOnCursor().equals(ItemStack.of(Material.APPLE, 3)), "other inputs unchanged");
            check(total(Material.APPLE) == 0 && total(Material.LAPIS_LAZULI) == 0 && total(Material.BRICK) == 0
                && total(Material.DIAMOND) == 2304 && queued().length == 0, "no added copies");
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
        var queue = Arrays.asList(queued());
        boolean preserved = Arrays.equals(data.get(key, PersistentDataType.BYTE_ARRAY), originalArchive);
        plugin.getLogger().info("TRANSFER SURVIVAL empty=" + builder.getInventory().isEmpty()
            + " cursor=" + builder.getItemOnCursor() + " queue=" + queue + " archiveUnchanged=" + preserved);
        check(builder.getGameMode() == GameMode.SURVIVAL && builder.getInventory().isEmpty()
            && builder.getItemOnCursor().isEmpty(), "Survival cannot claim");
        check(preserved && queue.size() == 3 && queue.containsAll(List.of(ItemStack.of(Material.APPLE, 3),
            ItemStack.of(Material.LAPIS_LAZULI, 5), ItemStack.of(Material.BRICK, 2))), "Creative inputs preserved");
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
            if (phase.equals("keepnestedfail")) {
                work.getTopInventory().setItem(2, ItemStack.of(Material.BRICK, 2));
            }
            closing = true;
            builder.closeInventory();
            closing = false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void close(InventoryCloseEvent event) {
        if (closing && event.getView() == work) closedDuringPrepare = true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void death(PlayerDeathEvent event) {
        if (event.getEntity() != builder) return;
        death = event;
        if (cancel) event.setCancelled(true);
    }
}
