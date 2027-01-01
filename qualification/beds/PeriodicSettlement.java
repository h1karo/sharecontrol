// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundListener;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal;
import static ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt.position;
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

/** Observe the installed NORMAL retry and MONITOR journal in the same real server tick. */
final class PeriodicSettlement extends BedFixture implements Listener {
    private final JavaPlugin owner;
    private final Runnable done;
    private final ItemStack credit = ItemStack.of(Material.AMETHYST_SHARD);
    private MovementJournal journal;
    private int due;
    private int slot;
    private boolean paidBeforeJournal;

    PeriodicSettlement(JavaPlugin plugin, Player player, World world, JavaPlugin owner, Runnable done) {
        super(plugin, player, world);
        this.owner = owner;
        this.done = done;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observe(ServerTickEndEvent event) {
        int tick = event.getTickNumber();
        if (due == 0 && tick % 20 == 18) {
            due = tick + 2;
            prepareDebt();
        } else if (due != 0 && tick == due - 1) {
            check(player.getInventory().all(Material.AMETHYST_SHARD).isEmpty(), "no early retry");
            var block = world.getBlockAt(10, 98, 7);
            check(block.isEmpty() && mark(block) == null, "free journal control");
            var air = new MovementIntent.State("minecraft:air", null);
            var stone = new MovementIntent.State("minecraft:stone", null);
            var pos = position(block);
            journal = installed(MovementJournal.class);
            journal.begin(block.getChunk(), new MovementIntent(Map.of(pos, air), Map.of(pos, stone)));
        } else if (due != 0 && tick == due) {
            check(paidBeforeJournal && !journal.contains(position(world.getBlockAt(10, 98, 7))),
                "retry before journal retirement");
            var inventory = player.getInventory();
            check(inventory.all(Material.AMETHYST_SHARD).size() == 1, "single periodic credit");
            inventory.setItem(slot, null);
            player.saveData();
            plugin.getLogger().info("BED PASS periodic credit before journal retirement tick=" + tick);
            done.run();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void afterRetry(ServerTickEndEvent event) {
        if (due != 0 && event.getTickNumber() == due) {
            paidBeforeJournal = credit.equals(player.getInventory().getItem(slot))
                && journal.contains(position(world.getBlockAt(10, 98, 7)));
        }
    }

    private void prepareDebt() {
        ProfileAccess access = id -> ProfileState.admitted(PlayerMode.SURVIVAL);
        var guard = new ProfileActionGuard(access, () -> ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot.Companion.recovery());
        var files = new PlayerFiles(Bukkit.getServer()::getLevelDirectory);
        var queue = BedRefundQueue.Companion.load(owner, access, guard, files, Bukkit::getPlayer);
        var inventory = player.getInventory();
        slot = inventory.getItem(7) == null ? 7 : 8;
        var debt = new PendingBedRefund(UUID.randomUUID(), player.getUniqueId(), slot, PlayerMode.SURVIVAL,
            new ItemData(credit.serializeAsBytes()));
        queue.record(player, debt);
        queue.close();
        queue.enqueue(debt);
        var dueKey = new NamespacedKey(owner, "bed_refund_due_" + debt.getId());
        check(player.getPersistentDataContainer().has(dueKey, PersistentDataType.BYTE_ARRAY)
            && inventory.all(Material.AMETHYST_SHARD).isEmpty(), "closed queue publishes without delivery");

        var original = inventory.getStorageContents();
        try {
            for (int i = 0; i < original.length; i++) inventory.setItem(i, ItemStack.of(Material.STONE, 64));
            installed(BedRefundListener.class).onJoin(new PlayerJoinEvent(player, net.kyori.adventure.text.Component.empty()));
            check(player.getPersistentDataContainer().has(dueKey), "full inventory keeps debt");
        } finally {
            inventory.setStorageContents(original);
        }
    }

    private <T> T installed(Class<T> type) {
        return Arrays.stream(ServerTickEndEvent.getHandlerList().getRegisteredListeners())
            .filter(r -> r.getPlugin() == owner).map(r -> r.getListener())
            .filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }
}
