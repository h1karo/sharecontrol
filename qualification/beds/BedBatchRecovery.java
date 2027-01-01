// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import ru.h1karo.sharecontrol.paper.blocks.changes.BlockChangeListener;
import java.util.*;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.blocks.policy.*;
import ru.h1karo.sharecontrol.messages.*;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.*;
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventMessages;
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.RestoreBlockStates;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges;
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarkBatches;
import ru.h1karo.sharecontrol.paper.blocks.mining.*;
import ru.h1karo.sharecontrol.paper.blocks.placement.MultipartBlockPlacement;
import ru.h1karo.sharecontrol.paper.blocks.placement.items.*;
import ru.h1karo.sharecontrol.paper.event.profiles.access.*;
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages;
import static org.bukkit.persistence.PersistentDataType.BYTE_ARRAY;
import static ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt.position;

/** Controlled settlement callbacks on real blocks. Native item use and delivery run separately. */
final class BedBatchRecovery extends BedFixture {
    private final Block foot, head;
    private final JavaPlugin owner;
    private final byte[] newer = BlockMarkFixture.v2("white_bed", new UUID(3, 5), new UUID(7, 11));
    private boolean interrupted;

    static BedBatchRecovery prepare(JavaPlugin plugin, Player player, World world) {
        var owner = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
        var foot = world.getBlockAt(10, 95, 7);
        return new BedBatchRecovery(plugin, player, world, owner, foot, foot.getRelative(BlockFace.EAST));
    }

    private BedBatchRecovery(JavaPlugin plugin, Player player, World world, JavaPlugin owner, Block foot, Block head) {
        super(plugin, player, world);
        this.owner = owner;
        this.foot = foot;
        this.head = head;
    }

    void run() {
        check(foot.isEmpty() && head.isEmpty() && mark(foot) == null && mark(head) == null, "free batch lane");
        placement(true, false);
        placement(true, true);
        placement(false, false);
        placement(false, true);
        cancelledRollbacks();
        ambiguousPair();
        publicationRetry(true);
        publicationRetry(false);
        BedCleanupCallbacks.run(owner, world);
        cleanup();
        plugin.getLogger().info("BED PASS partial mark, newer bed, withheld credit and deferred cleanup");
    }

    private void clear() {
        for (var block : List.of(foot, head)) {
            block.setType(Material.AIR, false);
            block.getChunk().getPersistentDataContainer().remove(BlockMarkFixture.key(block));
        }
    }

    private void placePair() {
        for (var block : List.of(foot, head)) {
            var bed = (Bed) Material.WHITE_BED.createBlockData();
            bed.setFacing(BlockFace.EAST);
            bed.setPart(block == foot ? Bed.Part.FOOT : Bed.Part.HEAD);
            block.setBlockData(bed, false);
        }
    }

    private BlockMultiPlaceEvent event(List<BlockState> states) {
        return new BlockMultiPlaceEvent(states, foot.getRelative(BlockFace.DOWN),
            ItemStack.of(Material.WHITE_BED), player, true, EquipmentSlot.HAND);
    }

    private void placement(boolean creative, boolean replace) {
        clear();
        if (!creative) markSupport(foot);
        if (!creative && replace) markSupport(head);
        byte[] previous = mark(foot);
        var states = List.of(foot.getState(), head.getState());
        placePair();
        var event = event(states);
        var refunds = new Debits();
        var uses = itemUses(refunds);
        if (!creative) uses.captureItem(event);
        interrupted = true;
        var batches = BatchFaults.intercept(owner, foot.getChunk(), (op, key, after) -> {
            if (!interrupted || !BlockMarkFixture.key(foot).equals(key)) return;
            if (op.equals(creative ? "set" : "remove") && after) throw new IllegalStateException("partial placement");
            if (op.equals(creative ? "remove" : "set") && !after) throw new IllegalStateException("cannot restore yet");
        });
        var pending = new PendingBlockChanges(plugin, ignored -> false);
        try {
            var placement = new MultipartBlockPlacement(batches, pending, new RestoreBlockStates(plugin.getLogger()),
                uses, messages(), plugin.getLogger());
            placement.prepare(event, rules(), creative);
            if (!creative) uses.findRefund(event).observeItemUse(player, refunds);
            pending.settle();
            check(pending.contains(foot) && pending.contains(head) && refunds.credits == 0, "hold ambiguous placement");
            check((mark(foot) != null) == creative && (mark(head) != null) == (!creative && replace), "one partial change");
            interrupted = false;
            if (replace) replaceBeforeRetry(creative);
            var other = head.getRelative(BlockFace.EAST);
            if (!creative) {
                var state = other.getState();
                other.setType(Material.WHITE_BED, false);
                var second = event(List.of(state));
                uses.captureItem(second);
                var attempt = uses.findRefund(second);
                attempt.observeItemUse(player, refunds);
                other.setType(Material.AIR, false);
                pending.reserve(List.of(other), () -> uses.settleRollback(attempt));
            }
            refunds.interruptPublication = !creative;
            pending.settle();
            if (!creative) {
                check(pending.contains(foot) && pending.contains(head) && !pending.contains(other) &&
                    refunds.accepted.equals(List.of(refunds.debit)), "second reservation settled despite first publication failure");
                verifyPlacement(false, replace, previous);
            }
            pending.settle();
            check(!pending.contains(foot) && !pending.contains(head), "release settled pair");
            check(refunds.credits == (creative ? 0 : 2), "one credit per confirmed debit");
            verifyPlacement(creative, replace, previous);
        } finally {
            pending.close();
        }
    }

    private void cancelledRollbacks() {
        clear();
        var refunds = new Debits();
        var uses = itemUses(refunds);
        var recorded = new ArrayList<PendingBedRefund>();
        for (var block : List.of(foot, head)) {
            var previous = block.getState();
            block.setType(Material.WHITE_BED, false);
            var event = event(List.of(previous));
            uses.captureItem(event);
            uses.findRefund(event).observeItemUse(player, refunds);
            recorded.add(refunds.debit);
            event.setCancelled(true);
            uses.finishDispatch(event, plugin.getLogger());
            block.setType(Material.AIR, false);
        }
        check(!recorded.getFirst().getId().equals(recorded.getLast().getId()), "independent debit IDs");
        refunds.interruptPublication = true;
        try (var pending = new PendingBlockChanges(plugin, ignored -> false)) {
            var changes = new BlockChangeListener(uses, pending);
            pending.reserve(List.of(foot), () -> {
                check(refunds.accepted.equals(List.of(recorded.getLast())), "cancellation published before settlement");
                foot.setType(Material.STONE, false);
                return true;
            });
            changes.onTickEnd(new ServerTickEndEvent(20, 1, 1));
            check(!pending.contains(foot), "same tick settlement");
            changes.onTickEnd(new ServerTickEndEvent(21, 1, 1));
            changes.onTickEnd(new ServerTickEndEvent(22, 1, 1));
        }
        check(foot.getType() == Material.STONE && refunds.accepted.equals(List.of(recorded.getLast(), recorded.getFirst())),
            "retry confirmed rollback once with original ID after position reuse");
    }

    private void replaceBeforeRetry(boolean creative) {
        if (creative) {
            for (var part : List.of(foot, head)) {
                part.getChunk().getPersistentDataContainer().set(BlockMarkFixture.key(part), BYTE_ARRAY, newer);
            }
        } else {
            head.setType(Material.STONE, false);
            head.getChunk().getPersistentDataContainer().remove(BlockMarkFixture.key(head));
        }
    }

    private void verifyPlacement(boolean creative, boolean replace, byte[] previous) {
        if (replace && !creative) {
            check(foot.isEmpty() && head.getType() == Material.STONE &&
                Arrays.equals(previous, mark(foot)) && mark(head) == null, "untouched head replaced and cleared");
        } else if (replace) {
            check(foot.getType() == Material.WHITE_BED && head.getType() == Material.WHITE_BED &&
                Arrays.equals(newer, mark(foot)) && Arrays.equals(newer, mark(head)), "newer identical bed");
        } else {
            check(foot.isEmpty() && head.isEmpty() && Arrays.equals(previous, mark(foot)) && mark(head) == null,
                "restore both blocks and prior bytes");
        }
    }

    private PlacementItemUses itemUses(Debits refunds) {
        var guard = new ProfileActionGuard(id -> { throw new AssertionError("unexpected profile lookup"); },
            () -> { throw new AssertionError("unexpected policy lookup"); });
        return new PlacementItemUses(refunds, guard, new ProfileInventoryUses(), PaperPlacementItemChecks.Companion.resolve());
    }

    private BlockRules rules() {
        return BlockRules.Companion.of(BlockRules.MarkedBlockBreakPolicy.PROTECT, Set.of(CreativeBlockMaterial.WHITE_BED));
    }

    private void ambiguousPair() {
        clear();
        var states = List.of(foot.getState(), head.getState());
        placePair();
        var footData = foot.getBlockData();
        var headData = head.getBlockData();
        var event = event(states);
        var refunds = new Debits();
        var uses = itemUses(refunds);
        uses.captureItem(event);
        var batches = new PaperBlockMarkBatches(owner, Bukkit.getServer());
        var pending = new PendingBlockChanges(plugin, ignored -> false);
        var log = Logger.getAnonymousLogger();
        var diagnostics = new ArrayList<String>();
        log.addHandler(new Handler() {
            public void publish(LogRecord record) {
                if (record.getLevel() == Level.SEVERE) diagnostics.add(record.getMessage());
            }
            public void flush() {}
            public void close() {}
        });
        try {
            var placement = new MultipartBlockPlacement(batches, pending, new RestoreBlockStates(log), uses, messages(), log);
            placement.prepare(event, rules(), false);
            uses.findRefund(event).observeItemUse(player, refunds);
            check(refunds.debit != null, "recorded debit before ambiguous rollback");
            var data = foot.getChunk().getPersistentDataContainer();
            byte[] a = {1, 4}, b = {2, 8};
            data.set(BlockMarkFixture.key(foot), BYTE_ARRAY, a);
            data.set(BlockMarkFixture.key(head), BYTE_ARRAY, b);
            for (int attempt = 1; attempt <= 21; attempt++) {
                pending.settle();
                boolean reserved = attempt < 20;
                check(pending.contains(foot) == reserved && pending.contains(head) == reserved, "reservation " + attempt);
                check(diagnostics.size() == (reserved ? 0 : 1), "one operator diagnostic at attempt 20");
                check(footData.equals(foot.getBlockData()) && headData.equals(head.getBlockData()) &&
                    Arrays.equals(a, mark(foot)) && Arrays.equals(b, mark(head)) && refunds.credits == 0,
                    "ambiguous bed preserved without credit at attempt " + attempt);
            }
            for (var block : List.of(foot, head)) {
                var position = position(block);
                check(diagnostics.getFirst().contains(position.toString()), "operator can locate both records");
            }
            plugin.getLogger().info("BED PASS controlled callbacks 19 held, 20 released, 21 no duplicate or credit");
        } finally {
            pending.close();
        }
    }

    private BlockEventMessages messages() {
        var catalog = new MessageCatalogStore(Set.of(RulesMessages.INSTANCE.getDomain()));
        var snapshot = catalog.loadPackaged(new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleSettings.Mode.FORCE));
        return new BlockEventMessages(plugin.getLogger(), new MessageService(() -> snapshot));
    }

    private int liveReads;

    private Block observedFoot() {
        return (Block) java.lang.reflect.Proxy.newProxyInstance(Block.class.getClassLoader(),
            new Class<?>[]{Block.class}, (proxy, method, args) -> {
                if (method.getName().equals("getBlockData")) liveReads++;
                var value = method.invoke(foot, args);
                if (!(value instanceof BlockState state)) return value;
                return java.lang.reflect.Proxy.newProxyInstance(BlockState.class.getClassLoader(),
                    new Class<?>[]{BlockState.class}, (ignored, query, parameters) ->
                        query.getName().equals("getBlock") ? proxy : query.invoke(state, parameters));
            });
    }

    private void publicationRetry(boolean confirmed) {
        clear();
        placePair();
        var data = foot.getChunk().getPersistentDataContainer();
        for (var part : List.of(foot, head)) data.set(BlockMarkFixture.key(part), BYTE_ARRAY, newer);
        interrupted = true;
        var batches = BatchFaults.intercept(owner, foot.getChunk(), (op, key, after) -> {
            if (interrupted && op.equals("remove") && !after) throw new IllegalStateException("before cleanup");
        });
        try (var pending = new PendingBlockChanges(plugin, ignored -> false)) {
            var cleanup = new BedMarkCleanup(() -> owner, batches, pending);
            var mining = new BedBlockMining(pending, new RestoreBlockStates(plugin.getLogger()), cleanup);
            liveReads = 0;
            var marked = (BedOriginReader.Result.Marked) new BedOriginReader(batches, pending).inspect(observedFoot());
            var attempt = mining.prepare(marked);
            var suffix = confirmed ? "_10_95_7_11_7" : "_10_95_7_11_7_orphan";
            var key = new NamespacedKey(owner, "bed_cleanup_" + marked.getMark().getRevision() + suffix);
            check(!data.has(key) && liveReads > 0, "empty slot and observed initial pair");
            var headData = head.getBlockData();
            attempt.reserve(() -> attempt.settle(marked.getMark(), confirmed));
            foot.setType(Material.AIR, false);
            var current = confirmed ? Material.AIR : Material.STONE;
            head.setType(current, false);
            data.set(key, BYTE_ARRAY, new byte[]{19});
            pending.settle();
            check(foot.isEmpty() && head.getType() == current && pending.contains(foot) && pending.contains(head)
                && Arrays.equals(mark(foot), newer) && Arrays.equals(mark(head), newer),
                "no restoration after confirmed removal or a replacement");

            var replacement = BlockMarkFixture.v2("white_bed", new UUID(3, 5), new UUID(7, 12));
            head.setBlockData(headData, false);
            data.set(BlockMarkFixture.key(head), BYTE_ARRAY, replacement);
            var neighbor = foot.getRelative(BlockFace.NORTH);
            int[] finished = {0};
            pending.reserve(List.of(neighbor), () -> { finished[0]++; return true; });
            liveReads = 0;
            pending.settle();
            check(liveReads == 0 && finished[0] == 1 && !pending.contains(neighbor)
                && pending.contains(foot) && pending.contains(head), "conflict leaves unrelated settlement free");
            data.remove(key);
            pending.settle();
            check(liveReads == 0 && finished[0] == 1 && !pending.contains(foot) && !pending.contains(head)
                && Arrays.equals(newer, data.get(key, BYTE_ARRAY)), "only confirmed publication releases pair");
            interrupted = false;
            cleanup.retry(new ServerTickEndEvent(20, 1, 1));
            check(!data.has(key) && foot.isEmpty() && mark(foot) == null
                && head.getType() == Material.WHITE_BED && Arrays.equals(mark(head), replacement),
                "conditional cleanup keeps the newer half");
            plugin.getLogger().info("BED PASS publication retries skip live reads, preserve replacement and neighbor confirmed=" + confirmed);
        }
    }

    private void cleanup() {
        clear();
        placePair();
        var data = foot.getChunk().getPersistentDataContainer();
        for (var part : List.of(foot, head)) data.set(BlockMarkFixture.key(part), BYTE_ARRAY, newer);
        interrupted = true;
        var batches = BatchFaults.intercept(owner, foot.getChunk(), (op, key, after) -> {
            if (!interrupted || !BlockMarkFixture.key(foot).equals(key)) return;
            if ((op.equals("remove") && after) || (op.equals("set") && !after)) {
                throw new IllegalStateException("partial cleanup");
            }
        });
        var pending = new PendingBlockChanges(plugin, ignored -> false);
        var cleanup = new BedMarkCleanup(() -> owner, batches, pending);
        var mining = new BedBlockMining(pending, new RestoreBlockStates(plugin.getLogger()), cleanup);
        var marked = (BedOriginReader.Result.Marked) new BedOriginReader(batches, pending).inspect(observedFoot());
        var attempt = mining.prepare(marked);
        var key = new NamespacedKey(owner, "bed_cleanup_" + marked.getMark().getRevision() + "_10_95_7_11_7");
        check(!data.has(key), "empty cleanup slot");
        try (pending) {
            attempt.reserve(() -> attempt.settle(marked.getMark(), true));
            foot.setType(Material.AIR, false);
            head.setType(Material.AIR, false);
            byte[] conflict = {17, 18};
            data.set(key, BYTE_ARRAY, conflict);
            pending.settle();
            check(pending.contains(foot) && pending.contains(head) && Arrays.equals(conflict, data.get(key, BYTE_ARRAY))
                && mark(foot) == null && Arrays.equals(newer, mark(head)), "conflicting intent retains both reservations");
            data.remove(key);
            liveReads = 0;
            pending.settle();
            check(liveReads == 0, "publication retry skips live bed data");
            check(!pending.contains(foot) && !pending.contains(head) && Arrays.equals(newer, data.get(key, BYTE_ARRAY))
                && foot.isEmpty() && head.isEmpty() && mark(foot) == null && Arrays.equals(newer, mark(head)),
                "confirmed deferral releases both reservations");
        }
        plugin.getLogger().info("BED PASS conflicting cleanup retains pair until confirmed publication");
        interrupted = false;
        data.set(BlockMarkFixture.key(foot), BYTE_ARRAY, new byte[]{42});
        cleanup.retry(new ServerTickEndEvent(20, 1, 1));
        check(data.has(key) && Arrays.equals(newer, mark(head)), "unreadable pair retains cleanup");
    }

    void resume() {
        var data = foot.getChunk().getPersistentDataContainer();
        var key = new NamespacedKey(owner, "bed_cleanup_" + new UUID(7, 11) + "_10_95_7_11_7");
        check(Arrays.equals(newer, data.get(key, BYTE_ARRAY)) && Arrays.equals(newer, mark(head)) &&
            Arrays.equals(new byte[]{42}, mark(foot)), "saved partial cleanup and unreadable record");
        markSupport(foot);
        byte[] replacement = mark(foot);
        later(30, () -> {
            check(!data.has(key) && Arrays.equals(replacement, mark(foot)) && mark(head) == null,
                "loaded cleanup clears only dismantled revision");
            plugin.getLogger().info("BED PASS saved partial cleanup retires after record repair");
        });
    }

    private static final class Debits implements SaveBedRefund {
        private PendingBedRefund debit;
        private final Map<UUID, PendingBedRefund> recorded = new HashMap<>();
        private final List<PendingBedRefund> accepted = new ArrayList<>();
        private int credits;
        private boolean interruptPublication;
        public void record(Player player, PendingBedRefund refund) { debit = refund; recorded.put(refund.getId(), refund); }
        public void committed(PendingBedRefund refund) { throw new AssertionError("unexpected commit"); }
        public void enqueue(PendingBedRefund refund) {
            check(recorded.get(refund.getId()) == refund, "same recorded debit");
            if (interruptPublication) {
                interruptPublication = false;
                throw new PublicationFailure(new IllegalStateException("unavailable rollback store"));
            }
            accepted.add(refund);
            credits++;
        }
    }
}
