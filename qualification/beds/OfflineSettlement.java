// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.event.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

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

    private void offlinePlacement(boolean rollback) {
        nativeFoot = world.getBlockAt(15, 91, rollback ? 5 : 3);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) {
            check(block.getType().isAir() && mark(block) == null, "fresh offline target");
            block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        }
        check(player.getGameMode() == GameMode.SURVIVAL, "eligible Survival owner");
        check(proofs().isEmpty(), "no earlier world proof");
        useBed(ItemStack.of(Material.WHITE_BED));
        checkPair();
        check(player.getInventory().isEmpty(), "server consumed the bed");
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

    void resume(boolean rollback) {
        var debit = debitKey();
        checkProof(debit, player.getPersistentDataContainer().get(debit, PersistentDataType.BYTE_ARRAY), rollback);
        check(player.getInventory().isEmpty(), "saved debit precedes recovery");
        later(45, () -> {
            var items = Arrays.stream(player.getInventory().getContents()).filter(i -> i != null && !i.isEmpty()).toList();
            check(items.equals(rollback ? List.of(ItemStack.of(Material.WHITE_BED)) : List.of()), "exact credit after retries");
            check(player.getGameMode() == GameMode.SURVIVAL && world.getEntitiesByClass(Item.class).isEmpty(), "no other reward");
            check(proofs().isEmpty() && !player.getPersistentDataContainer().has(debit), "proof retired after restart");
            plugin.getLogger().info("BED PASS restart " + (rollback ? "one credit" : "no credit") + " " + debit);
            if (rollback) {
                afterSettlement = () -> offlinePlacement(false);
            } else {
                Bukkit.shutdown();
            }
        });
    }
}
