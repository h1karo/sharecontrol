// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import qualification.BatchFaults;
import qualification.BlockMarkFixture;
import ru.h1karo.sharecontrol.core.blocks.BlockPosition;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark;
import ru.h1karo.sharecontrol.core.blocks.marks.batch.*;
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException.Guarantee;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementCodec;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal;
import static org.bukkit.persistence.PersistentDataType.BYTE_ARRAY;
import static ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt.position;

/** Interrupt real chunk writes while a valid movement intent shares the same PDC. */
final class BatchStorageProbe {
    private final JavaPlugin plugin;
    private Block source, target;
    private PersistentDataContainer data;
    private NamespacedKey from, to, neighbor, journal;
    private final NamespacedKey foreign = new NamespacedKey("other", "counter");
    private final UUID owner = new UUID(6, 8);
    private final byte[] original = BlockMarkFixture.v1("stone", owner);
    private final byte[] newer = BlockMarkFixture.v2("stone", owner, new UUID(2, 9));
    private final BlockMark mark = new BlockMark("stone", new BlockAttribution(owner), null);
    private final Map<BlockPosition, BlockMarkBatchChange> changes = new LinkedHashMap<>();
    private final RuntimeException primary = new IllegalStateException("interrupted mark write");

    BatchStorageProbe(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    private void prepare(Block corner) {
        source = corner.getRelative(-1, 0, 0);
        target = corner.getRelative(-2, 0, 0);
        data = source.getChunk().getPersistentDataContainer();
        from = BlockMarkFixture.key(source);
        to = BlockMarkFixture.key(target);
        neighbor = BlockMarkFixture.key(corner);
        journal = new NamespacedKey(plugin, "movement_batch_probe");
        changes.put(position(source), new BlockMarkBatchChange("air", null));
        changes.put(position(target), new BlockMarkBatchChange("stone", mark));
    }

    private static void require(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }

    private void verifyRouting() {
        var chunk = source.getChunk();
        var id = chunk.getWorld().getUID();
        var server = BatchFaults.server(plugin, chunk, (op, key, after) -> {
            throw new AssertionError("lookup touched storage");
        });
        expectWrongAddress(() -> server.getWorld(new UUID(id.getMostSignificantBits() ^ 1, id.getLeastSignificantBits())));
        expectWrongAddress(() -> server.getWorld(chunk.getWorld().getName()));
        var world = server.getWorld(id);
        expectWrongAddress(() -> world.getChunkAt(chunk.getX() + 1, chunk.getZ()));
        expectWrongAddress(() -> world.getChunkAt(chunk.getX(), chunk.getZ() - 1));
        expectWrongAddress(() -> world.getChunkAt(chunk.getX(), chunk.getZ(), false));
        var routed = world.getChunkAt(chunk.getX(), chunk.getZ());
        require(routed.getWorld().getUID().equals(id) && routed.getX() == chunk.getX()
            && routed.getZ() == chunk.getZ(), "matching chunk");
        plugin.getLogger().info("BLOCK PASS batch fixture rejects wrong UUID, X, Z and overloads");
    }

    private static void expectWrongAddress(Runnable lookup) {
        try {
            lookup.run();
            throw new AssertionError("unexpected address routed to batch chunk");
        } catch (BatchFaults.UnexpectedLookup expected) {
            // No block, chunk data or mark is written at the rejected address.
        }
    }

    void run(Block corner) throws Exception {
        prepare(corner);
        verifyRouting();
        var keys = List.of(from, to, neighbor, journal, foreign);
        require(Bukkit.isPrimaryThread() && source.isEmpty() && target.isEmpty(), "unused server-thread pair");
        for (var key : keys) require(!data.has(key), "free fixture key " + key);
        var intent = intent();
        var bytes = MovementCodec.INSTANCE.encode(intent);
        try {
            target.setType(Material.STONE, false);
            data.set(journal, BYTE_ARRAY, bytes);
            data.set(neighbor, BYTE_ARRAY, newer);
            data.set(foreign, PersistentDataType.INTEGER, 17);
            for (var fault : Fault.values()) {
                exercise(fault);
                require(Arrays.equals(bytes, data.get(journal, BYTE_ARRAY)), "movement preserved " + fault);
                require(Arrays.equals(newer, data.get(neighbor, BYTE_ARRAY)), "unrelated mark " + fault);
                require(data.get(foreign, PersistentDataType.INTEGER) == 17, "foreign entry " + fault);
            }
            exerciseJournal(bytes);
        } finally {
            keys.forEach(data::remove);
            target.setType(Material.AIR, false);
        }
    }

    private MovementIntent intent() {
        var stone = new MovementIntent.State("minecraft:stone", mark);
        var air = new MovementIntent.State("minecraft:air", null);
        var before = new LinkedHashMap<BlockPosition, MovementIntent.State>();
        before.put(position(source), stone);
        before.put(position(target), air);
        return new MovementIntent(before, Map.of(position(source), air, position(target), stone));
    }

    private enum Fault { BEFORE, AFTER_FIRST, BEFORE_RESTORE, SAME_CAUSE, AFTER_RESTORE, REPLACED, REREAD }

    private void exercise(Fault fault) {
        data.set(from, BYTE_ARRAY, original);
        data.remove(to);
        var recovery = fault == Fault.SAME_CAUSE ? primary : new IllegalArgumentException("recovery");
        var batches = BatchFaults.intercept(plugin, source.getChunk(), (op, key, after) -> {
            if (from.equals(key) && op.equals("remove") && after == (fault != Fault.BEFORE)) {
                if (fault == Fault.REPLACED) data.set(from, BYTE_ARRAY, newer);
                throw primary;
            }
            if (from.equals(key) && op.equals("set")) {
                if (!after && fault == Fault.BEFORE_RESTORE) throw recovery;
                if (after && (fault == Fault.AFTER_RESTORE || fault == Fault.SAME_CAUSE)) throw recovery;
            }
            if (fault == Fault.REREAD && from.equals(key) && op.equals("has") && !after && !data.has(from)) {
                throw recovery;
            }
        });
        var read = (BlockMarkBatches.BlockMarkBatchReadResult.Available) batches.readBatch(List.copyOf(changes.keySet()));
        try {
            batches.writeBatch(read.getSnapshot(), changes);
            throw new AssertionError("unreported " + fault);
        } catch (BlockMarkBatchWriteException failure) {
            var uncertain = fault == Fault.BEFORE_RESTORE || fault == Fault.REPLACED || fault == Fault.REREAD;
            require(failure.getGuarantee() == (uncertain ? Guarantee.UNCONFIRMED : Guarantee.RESTORED), "proof " + fault);
            require(failure.getCause() == primary && primary.getSuppressed().length == 0, "isolated cause " + fault);
            int count = switch (fault) {
                case REREAD -> 2;
                case BEFORE_RESTORE, AFTER_RESTORE, SAME_CAUSE -> 1;
                default -> 0;
            };
            require(failure.getSuppressed().length == count, "recovery count " + fault);
            for (var error : failure.getSuppressed()) require(error == recovery, "provider evidence " + fault);
            byte[] expected = fault == Fault.REPLACED ? newer : uncertain ? null : original;
            require(Arrays.equals(expected, data.get(from, BYTE_ARRAY)) && !data.has(to), "exact records " + fault);
            plugin.getLogger().info("BLOCK PASS batch " + fault + " " + failure.getGuarantee());
        }
    }

    private void exerciseJournal(byte[] bytes) {
        data.set(from, BYTE_ARRAY, original);
        boolean[] fail = {true};
        var batches = BatchFaults.intercept(plugin, source.getChunk(), (op, key, after) -> {
            if (!fail[0] || !from.equals(key)) return;
            if ((op.equals("remove") && after) || (op.equals("set") && !after)) throw primary;
        });
        var movement = new MovementJournal(plugin, batches);
        movement.start();
        try {
            movement.retry(new ServerTickEndEvent(20, 1, 1));
            require(!data.has(from) && !data.has(to), "partial transfer");
            fail[0] = false;
            movement.retry(new ServerTickEndEvent(21, 1, 1));
            require(Arrays.equals(bytes, data.get(journal, BYTE_ARRAY)) && movement.contains(position(source))
                && movement.contains(position(target)) && !movement.contains(position(source.getRelative(0, -1, 0))),
                "partial transfer guards only intended positions");
            data.set(from, BYTE_ARRAY, original);
            movement.retry(new ServerTickEndEvent(22, 1, 1));
            require(!data.has(journal) && !movement.contains(position(source)) && !data.has(from)
                && Arrays.equals(original, data.get(to, BYTE_ARRAY)), "repaired transfer settles once");
            plugin.getLogger().info("BLOCK PASS partial transfer retains journal until complete repair");
        } finally {
            movement.stop();
        }
    }
}
