// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.event.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess;
import ru.h1karo.sharecontrol.core.profiles.ProfileState;
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundQueue;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard;
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles;

final class OfflineSettlement extends NativeBedUse {

    OfflineSettlement(JavaPlugin plugin, Player player, World world) {
        super(plugin, player, world);
    }

    void scheduleRollback() {
        afterSettlement = () -> offlinePlacement(true);
    }

    // Place after ShareControl's NORMAL settlement so Paper can finish the kick before the next one.
    private Runnable afterSettlement;
    private UUID disconnecting;

    @EventHandler(priority = EventPriority.MONITOR)
    public void placeAfterSettlement(ServerTickEndEvent event) {
        if (afterSettlement == null) return;
        var action = afterSettlement;
        afterSettlement = null;
        action.run();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void beforeSettlement(ServerTickEndEvent event) {
        if (disconnecting == null) return;
        check(Bukkit.getPlayer(disconnecting) == null && !player.isConnected(), "quit before tick settlement");
        check(proofs().isEmpty(), "no proof until settlement");
        plugin.getLogger().info("BED OFFLINE owner=" + disconnecting + " disconnected before settlement");
        disconnecting = null;
    }

    private ItemStack originalBed() {
        var bed = ItemStack.of(Material.WHITE_BED);
        bed.editMeta(meta -> meta.displayName(net.kyori.adventure.text.Component.text("Offline rollback 18")));
        return bed;
    }

    private void verifyInventory(boolean credited) {
        var items = Arrays.stream(player.getInventory().getContents()).filter(i -> i != null && !i.isEmpty()).toList();
        check(items.equals(credited ? List.of(originalBed()) : List.of()), "exact original credit including metadata");
    }

    private void offlinePlacement(boolean rollback) {
        nativeFoot = world.getBlockAt(15, 91, rollback ? 5 : 3);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) {
            check(block.getType().isAir() && mark(block) == null, "fresh offline target");
            block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        }
        check(player.getGameMode() == GameMode.SURVIVAL, "eligible Survival owner");
        check(proofs().isEmpty(), "no earlier world proof");
        if (!rollback) {
            var inventory = player.getInventory();
            inventory.setHeldItemSlot((inventory.getHeldItemSlot() + 1) % 9);
            check(inventory.getItemInMainHand().isEmpty(), "independent placement slot");
        }
        useBed(rollback ? originalBed() : ItemStack.of(Material.WHITE_BED));
        checkPair();
        verifyInventory(!rollback);
        var debit = debitKey();
        var bytes = player.getPersistentDataContainer().get(debit, PersistentDataType.BYTE_ARRAY);
        check(bytes != null && bytes.length > 0, "debit before disconnect");
        if (rollback) {
            // A newer head prevents commit. Only the original foot belongs to this rollback.
            nativeHead.setType(Material.STONE, false);
            markSupport(nativeHead);
        }
        var replacement = mark(nativeHead);
        var owner = player.getUniqueId();
        player.kick(net.kyori.adventure.text.Component.text("Offline settlement"));
        disconnecting = owner;
        plugin.getLogger().info("BED OFFLINE kick after debit=" + debit);
        later(25, () -> {
            check(disconnecting == null && Bukkit.getPlayer(owner) == null, "owner remains offline");
            checkProof(debit, bytes, rollback);
            if (rollback) {
                check(nativeFoot.getType().isAir() && nativeHead.getType() == Material.STONE &&
                    replacement != null && Arrays.equals(replacement, mark(nativeHead)),
                    "restored foot and preserved replacement");
            } else {
                checkPair();
            }
            check(world.getEntitiesByClass(Item.class).isEmpty(), "no offline drops");
            plugin.getLogger().info("BED PASS offline " + (rollback ? "rollback" : "commit") + " " + debit);
            Bukkit.shutdown();
        });
    }

    private Set<NamespacedKey> proofs() {
        var keys = new HashSet<NamespacedKey>();
        for (var key : world.getPersistentDataContainer().getKeys()) {
            if (key.toString().startsWith("sharecontrol:bed_refund_")) keys.add(key);
        }
        return keys;
    }

    private NamespacedKey debitKey() {
        var keys = player.getPersistentDataContainer().getKeys().stream()
            .filter(key -> key.toString().startsWith("sharecontrol:bed_refund_debit_")).toList();
        check(keys.size() == 1, "one debit");
        return keys.getFirst();
    }

    private void checkProof(NamespacedKey debit, byte[] bytes, boolean rollback) {
        var proof = NamespacedKey.fromString(debit.toString().replace("_debit_", rollback ? "_rollback_" : "_placed_"));
        check(proofs().equals(Set.of(proof)) && bytes != null &&
            Arrays.equals(bytes, world.getPersistentDataContainer().get(proof, PersistentDataType.BYTE_ARRAY)),
            "one matching world proof");
    }

    // Exercise one failed removal on the real player PDC before the ordinary save.
    private PersistentDataContainer interruptRemoval(NamespacedKey key, java.util.concurrent.atomic.AtomicBoolean once) {
        var records = player.getPersistentDataContainer();
        return (PersistentDataContainer) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                if (method.getName().equals("remove") && key.equals(args[0]) && once.compareAndSet(false, true)) {
                    throw new IllegalStateException("interrupted native receipt removal");
                }
                return method.invoke(records, args);
            });
    }

    // A separate controlled debit on the connected Paper player.
    private void verifyInterruptedSave(boolean persist) {
        var sc = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
        var files = new PlayerFiles(Bukkit.getServer()::getLevelDirectory);
        var id = UUID.randomUUID();
        var key = new NamespacedKey(sc, "bed_refund_receipt_" + id);
        var inventory = player.getInventory();
        int slot = inventory.getItem(7) == null ? 7 : 8;
        var item = ItemStack.of(Material.AMETHYST_SHARD);
        var debt = new PendingBedRefund(id, player.getUniqueId(), slot, PlayerMode.SURVIVAL, new ItemData(item.serializeAsBytes()));
        var intercepted = new java.util.concurrent.atomic.AtomicBoolean();
        var removal = new java.util.concurrent.atomic.AtomicBoolean();
        var records = persist ? player.getPersistentDataContainer() : interruptRemoval(key, removal);
        var target = (Player) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Player.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getPersistentDataContainer")) return records;
                if (method.getName().equals("saveData") && player.getPersistentDataContainer().has(key)
                        && intercepted.compareAndSet(false, true)) {
                    if (persist) player.saveData();
                    throw new IllegalStateException("interrupted native credit save, persisted=" + persist);
                }
                return method.invoke(player, args);
            });
        ProfileAccess access = owner -> ProfileState.admitted(PlayerMode.SURVIVAL);
        var guard = new ProfileActionGuard(access, () -> ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot.Companion.recovery());
        var queue = BedRefundQueue.Companion.load(sc, access, guard, files, owner -> owner.equals(player.getUniqueId()) ? target : null);
        queue.record(target, debt);
        queue.enqueue(debt);
        check(intercepted.get() && !player.getPersistentDataContainer().has(key), "live receipt restored");
        verifyInventory(true);
        if (!persist) {
            check(removal.get(), "interrupted receipt removal before effect");
            player.saveData();
        }
        var saved = files.find(player.getUniqueId(), PlayerFiles.Save.PRIMARY);
        var values = saved.getCompound("BukkitValues");
        var entries = saved.getList(saved.get("Inventory") == null ? "inventory" : "Inventory");
        boolean stored = false;
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getCompound(i);
            if ("minecraft:amethyst_shard".equals(entry.getString("id"))) stored = true;
        }
        check(entries.size() == (persist ? 2 : 1) && stored == persist, "native inventory on disk " + saved.keySet());
        check(persist ? Arrays.equals(values.getByteArray(key.toString()), new byte[]{1, 1, (byte) slot})
            : values.get(key.toString()) == null, "native receipt on disk");
        queue.retry();
        queue.retry();
        check(item.equals(inventory.getItem(slot)) && inventory.all(Material.AMETHYST_SHARD).size() == 1,
            "exact credit after interrupted native save");
        queue.close();
        inventory.setItem(slot, null);
        player.saveData();
        plugin.getLogger().info("BED PASS native interrupted credit persisted=" + persist + " " + id);
    }

    void resume(boolean rollback) {
        var debit = debitKey();
        checkProof(debit, player.getPersistentDataContainer().get(debit, PersistentDataType.BYTE_ARRAY), rollback);
        verifyInventory(!rollback);
        later(45, () -> {
            verifyInventory(true);
            check(player.getGameMode() == GameMode.SURVIVAL && world.getEntitiesByClass(Item.class).isEmpty(), "no other reward");
            check(proofs().isEmpty() && !player.getPersistentDataContainer().has(debit), "proof retired after restart");
            plugin.getLogger().info("BED PASS restart " + (rollback ? "one credit" : "no credit") + " " + debit);
            if (rollback) {
                afterSettlement = () -> offlinePlacement(false);
            } else {
                var first = NamespacedKey.fromString(System.getProperty("bed.rollback"));
                var data = player.getPersistentDataContainer();
                check(!first.equals(debit) && !data.has(first), "first debit still retired");
                plugin.getLogger().info("BED PASS retained original named credit " + first);
                verifyInterruptedSave(false);
                verifyInterruptedSave(true);
                verifyInventory(true);
                var sc = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
                Bukkit.getPluginManager().registerEvents(new PeriodicSettlement(plugin, player, world, sc, () -> {
                    verifyInventory(true);
                    Bukkit.shutdown();
                }), plugin);
            }
        });
    }
}
