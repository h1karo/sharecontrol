// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.*;
import java.util.logging.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.blocks.BlockPosition;
import ru.h1karo.sharecontrol.core.blocks.marks.batch.*;
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarkBatches;
import ru.h1karo.sharecontrol.paper.blocks.mining.BedMarkCleanup;
import static org.bukkit.persistence.PersistentDataType.BYTE_ARRAY;
import static qualification.BedFixture.check;
import static ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt.position;

/** Register real chunk records synchronously while a failed mark read is being reported. */
final class BedCleanupCallbacks {
    private enum Action { COMPLETE_AND_REGISTER, LOAD, REENTER }

    static void run(JavaPlugin owner, World world) {
        boolean passed = true;
        for (var action : Action.values()) passed &= exercise(owner, world, action);
        check(passed, "bed cleanup callback recovery");
        owner.getLogger().info("BED PASS cleanup retries across chunk registrations");
    }

    private static boolean exercise(JavaPlugin owner, World world, Action action) {
        var first = new Pair(world, 4);
        var second = new Pair(world, 20);
        var added = new Pair(world, action == Action.COMPLETE_AND_REGISTER ? 8 : 36);
        var data = second.foot.getChunk().getPersistentDataContainer();
        var unknown = new NamespacedKey(owner, "bed_cleanup_unknown");
        byte[] malformed = {17, 31};
        byte[] replacement = BlockMarkFixture.v2("white_bed", new UUID(2, 1), new UUID(8, 9));
        var failure = new IllegalStateException("interrupted bed mark read");
        var ordinary = new PaperBlockMarkBatches(owner, owner.getServer());
        var interrupted = BatchFaults.intercept(owner, first.foot.getChunk(), (op, key, after) -> {
            if (!after && op.equals("get") && BlockMarkFixture.key(first.foot).equals(key)) throw failure;
        });
        var batches = new BlockMarkBatches() {
            boolean armed = true;
            public BlockMarkBatchReadResult readBatch(List<BlockPosition> positions) {
                if (armed && positions.contains(position(first.foot))) {
                    armed = false;
                    return interrupted.readBatch(positions);
                }
                return ordinary.readBatch(positions);
            }
            public BlockMarkBatchWriteResult writeBatch(BlockMarkBatchSnapshot snapshot,
                                                        Map<BlockPosition, BlockMarkBatchChange> changes) {
                return ordinary.writeBatch(snapshot, changes);
            }
        };
        var cleanup = new BedMarkCleanup(() -> owner, batches, ignored -> false);
        var observer = new Handler() {
            int calls;
            public void flush() {}
            public void close() {}
            public void publish(LogRecord record) {
                if (record.getThrown() != failure) return;
                check(++calls == 1 && first.pending() && second.pending(), "failed read before independent cleanup");
                if (action == Action.COMPLETE_AND_REGISTER) {
                    var independent = new BedMarkCleanup(() -> owner, ordinary, ignored -> false);
                    first.register(independent);
                    independent.retry(tick(20));
                    check(first.cleared(), "completed original during warning");
                }
                added.seed();
                added.register(cleanup);
                if (action == Action.REENTER) cleanup.retry(tick(20));
            }
        };

        first.seed();
        second.seed();
        check(!data.has(unknown), "free unknown cleanup slot");
        data.set(unknown, BYTE_ARRAY, malformed);
        first.register(cleanup);
        second.register(cleanup);
        owner.getLogger().addHandler(observer);
        try {
            cleanup.retry(tick(19));
            check(observer.calls == 0 && first.pending() && second.pending(), "no early retry");
            try {
                cleanup.retry(tick(20));
            } finally {
                owner.getLogger().info("BED callback " + action + " reports=" + observer.calls
                    + " firstPending=" + first.pending() + " secondCleared=" + second.cleared()
                    + " addedPending=" + added.pending());
            }
            boolean completed = action == Action.COMPLETE_AND_REGISTER;
            boolean due = observer.calls == 1 && (completed ? first.cleared() : first.pending())
                && second.cleared() && added.pending() && Arrays.equals(malformed, data.get(unknown, BYTE_ARRAY));
            var storage = added.foot.getChunk().getPersistentDataContainer();
            storage.set(BlockMarkFixture.key(added.head), BYTE_ARRAY, replacement);
            cleanup.retry(tick(39));
            due &= storage.has(added.key) && (completed || first.pending());
            cleanup.retry(tick(40));
            boolean recovered = first.cleared() && second.cleared() && !storage.has(added.key)
                && !storage.has(BlockMarkFixture.key(added.foot))
                && Arrays.equals(replacement, storage.get(BlockMarkFixture.key(added.head), BYTE_ARRAY))
                && Arrays.equals(malformed, data.get(unknown, BYTE_ARRAY));
            owner.getLogger().info("BED callback " + action + " due=" + due + " recovered=" + recovered);
            return due && recovered;
        } finally {
            owner.getLogger().removeHandler(observer);
            data.remove(unknown);
            for (var pair : List.of(first, second, added)) pair.reset();
        }
    }

    private static ServerTickEndEvent tick(int number) {
        return new ServerTickEndEvent(number, 1, 1);
    }

    private static final class Pair {
        final Block foot, head;
        final NamespacedKey key;
        final byte[] mark;

        Pair(World world, int x) {
            foot = world.getBlockAt(x, 101, 6);
            head = world.getBlockAt(x + 1, 101, 6);
            var revision = new UUID(12, x);
            key = new NamespacedKey("sharecontrol", "bed_cleanup_" + revision + "_" + x + "_101_6_" + (x + 1) + "_6");
            mark = BlockMarkFixture.v2("white_bed", new UUID(5, x), revision);
            check(foot.isEmpty() && head.isEmpty() && cleared(), "free cleanup lane " + x);
        }

        void register(BedMarkCleanup cleanup) {
            cleanup.onLoad(new ChunkLoadEvent(foot.getChunk(), false));
        }

        void seed() {
            var data = foot.getChunk().getPersistentDataContainer();
            for (var entry : entries()) data.set(entry, BYTE_ARRAY, mark);
        }

        boolean pending() {
            var data = foot.getChunk().getPersistentDataContainer();
            return entries().stream().allMatch(entry -> Arrays.equals(mark, data.get(entry, BYTE_ARRAY)));
        }

        boolean cleared() {
            return entries().stream().noneMatch(foot.getChunk().getPersistentDataContainer()::has);
        }

        void reset() {
            var data = foot.getChunk().getPersistentDataContainer();
            for (var entry : entries()) data.remove(entry);
        }

        private List<NamespacedKey> entries() {
            return List.of(key, BlockMarkFixture.key(foot), BlockMarkFixture.key(head));
        }
    }
}
