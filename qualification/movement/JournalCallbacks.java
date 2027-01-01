// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.Arrays;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.event.world.ChunkLoadEvent;
import qualification.BatchFaults;
import qualification.BlockMarkFixture;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementCodec;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal;
import static org.bukkit.persistence.PersistentDataType.BYTE_ARRAY;
import static ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt.position;

/** Explicit synchronous logging callbacks during retirement on the disposable transfer lane. */
final class JournalCallbacks {
    private enum Action { REENTER, STOP, RELOAD, READ_FAILURE }

    private final MovementFixture fixture;
    private final MovementJournal journal;
    private final Block source, target;
    private final MovementIntent transfer;

    JournalCallbacks(MovementFixture fixture, MovementJournal journal, Block source, Block target, MovementIntent transfer) {
        this.fixture = fixture;
        this.journal = journal;
        this.source = source;
        this.target = target;
        this.transfer = transfer;
    }

    void run() {
        boolean safe = true;
        for (var action : Action.values()) {
            if (!exercise(action)) safe = false;
        }
        fixture.check(safe, "synchronous retirement callbacks preserve chunk ownership");
    }

    private NamespacedKey begin(MovementIntent intent) {
        var chunk = source.getChunk();
        var data = chunk.getPersistentDataContainer();
        var expected = MovementCodec.INSTANCE.encode(intent);
        journal.begin(chunk, intent);
        return data.getKeys().stream().filter(key -> key.toString().startsWith("sharecontrol:movement_"))
            .filter(key -> Arrays.equals(expected, data.get(key, BYTE_ARRAY))).findFirst().orElseThrow();
    }

    private boolean exercise(Action action) {
        var chunk = source.getChunk();
        var data = chunk.getPersistentDataContainer();
        var firstBlock = source.getRelative(0, 1, 0);
        var neighbor = position(target.getRelative(0, 1, 0));
        fixture.check(firstBlock.isEmpty() && fixture.empty(firstBlock) && source.isEmpty() && target.isEmpty()
            && fixture.empty(source) && fixture.empty(target) && fixture.journalCount(source.getX(), source.getZ()) == 0,
            "free callback lane " + action);
        var air = Map.of(position(firstBlock), new MovementIntent.State("minecraft:air", null));
        var first = begin(new MovementIntent(air, air));
        source.setType(Material.STONE, false);
        fixture.mark(source);
        var second = begin(transfer);
        source.setType(Material.AIR, false);
        target.setType(Material.STONE, false);

        var removed = new IllegalStateException("controlled after removal " + action);
        var unreadable = new IllegalStateException("controlled read after removal");
        int[] removes = {0, 0};
        boolean[] removedFirst = {false};
        int[] nestedCalls = {0};
        var nested = BatchFaults.interceptChunk(chunk, (op, key, after) -> {
            if (!after) nestedCalls[0]++;
        }, key -> false);
        var wrapped = BatchFaults.interceptChunk(chunk, (op, key, after) -> {
            if (op.equals("remove") && !after) {
                if (first.equals(key)) removes[0]++;
                else if (second.equals(key)) removes[1]++;
                else throw new AssertionError("unexpected removal " + key);
            }
            if (!first.equals(key)) return;
            if (op.equals("remove") && after) {
                removedFirst[0] = !data.has(first);
                throw removed;
            }
            if (op.equals("has") && !after && removedFirst[0] && action == Action.READ_FAILURE) throw unreadable;
        }, key -> false);

        var logger = Bukkit.getPluginManager().getPlugin("ShareControl").getLogger();
        var observer = new Handler() {
            int callbacks, readFailures;
            public void flush() {}
            public void close() {}
            public void publish(LogRecord record) {
                if (record.getThrown() == unreadable) readFailures++;
                if (record.getThrown() != removed || ++callbacks != 1) return;
                switch (action) {
                    case REENTER -> journal.settleLoaded(nested, 20);
                    case STOP -> journal.stop();
                    case RELOAD -> journal.onLoad(new ChunkLoadEvent(chunk, false));
                    case READ_FAILURE -> { }
                }
            }
        };
        logger.addHandler(observer);
        try {
            journal.settleLoaded(wrapped, 20);
        } finally {
            logger.removeHandler(observer);
        }

        boolean quarantine = action == Action.READ_FAILURE;
        boolean transferred = action == Action.REENTER;
        boolean guarded = quarantine || action == Action.RELOAD;
        boolean retained = Arrays.equals(MovementCodec.INSTANCE.encode(transfer), data.get(second, BYTE_ARRAY));
        boolean safe = removedFirst[0] && nestedCalls[0] == 0
            && observer.callbacks == 1 && observer.readFailures == (quarantine ? 1 : 0)
            && removes[0] == 1 && removes[1] == (transferred ? 1 : 0) && !data.has(first)
            && journal.contains(position(firstBlock)) == quarantine && journal.contains(neighbor) == quarantine
            && journal.contains(position(source)) == guarded && journal.contains(position(target)) == guarded
            && (transferred ? !data.has(second) && fixture.empty(source) && fixture.marked(target, "stone")
                : retained && fixture.marked(source, "stone") && fixture.empty(target));
        fixture.plugin.getLogger().info("CALLBACK " + action + " reports=" + observer.callbacks + "/" + observer.readFailures
            + " removedFirst=" + removedFirst[0] + " nestedCalls=" + nestedCalls[0]
            + " removes=" + Arrays.toString(removes) + " firstGuard=" + journal.contains(position(firstBlock))
            + " neighborGuard=" + journal.contains(neighbor) + " secondGuard=" + journal.contains(position(source))
            + " secondRetained=" + retained + " safe=" + safe);

        if (action == Action.STOP) journal.start();
        else if (quarantine || !safe) journal.onLoad(new ChunkLoadEvent(chunk, false));
        journal.settleLoaded(chunk, 21);
        fixture.check(!data.has(first) && !data.has(second) && !journal.contains(neighbor)
            && !journal.contains(position(firstBlock)) && !journal.contains(position(source))
            && !journal.contains(position(target)) && fixture.empty(source) && fixture.marked(target, "stone"),
            "callback recovery on next settlement " + action);
        data.remove(BlockMarkFixture.key(target));
        target.setType(Material.AIR, false);
        return safe;
    }
}
