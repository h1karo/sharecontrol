// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import qualification.BatchFaults;
import qualification.BlockMarkFixture;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementCodec;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal;
import static org.bukkit.persistence.PersistentDataType.BYTE_ARRAY;
import static org.bukkit.persistence.PersistentDataType.STRING;
import static ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt.position;

/** Interrupt only the registered journal's chunk access. Mark transfers use the installed batch adapter. */
final class JournalRetirement {
    private enum Fault { NONE, SILENT, BEFORE, AFTER, UNREADABLE, REPLACED, WRONG_TYPE, REFILLED, REFILLED_TYPE }

    private final MovementFixture fixture;
    private final MovementJournal journal;
    private final Block source, target;
    private final MovementIntent intent;
    private final NamespacedKey foreign = new NamespacedKey("other", "movement_control");

    JournalRetirement(MovementFixture fixture, MovementJournal journal, Block source, Block target, MovementIntent intent) {
        this.fixture = fixture;
        this.journal = journal;
        this.source = source;
        this.target = target;
        this.intent = intent;
    }

    void run() {
        var data = source.getChunk().getPersistentDataContainer();
        fixture.check(!data.has(foreign) && source.isEmpty() && target.isEmpty()
            && fixture.empty(source) && fixture.empty(target), "free journal retirement lane");
        data.set(foreign, STRING, "untouched");
        for (var fault : Fault.values()) exercise(fault);
        boolean silent = extension(Fault.SILENT);
        boolean before = extension(Fault.BEFORE);
        fixture.check(silent && before, "settled extensions reject empty retraction during retirement");
        data.remove(foreign);
    }

    private boolean extension(Fault fault) {
        var base = source.getRelative(BlockFace.WEST);
        var chunk = source.getChunk();
        var data = chunk.getPersistentDataContainer();
        fixture.check(base.isEmpty() && fixture.empty(base), "free actuator " + fault);
        base.setBlockData(Bukkit.createBlockData("minecraft:sticky_piston[facing=east,extended=false]"), false);
        source.setType(Material.STONE, false);
        fixture.mark(source);
        var before = new LinkedHashMap<>(intent.getBefore());
        before.put(position(base), new MovementIntent.State(base.getBlockData().getAsString(), null));
        var extended = Bukkit.createBlockData("minecraft:sticky_piston[facing=east,extended=true]");
        var head = Bukkit.createBlockData("minecraft:piston_head[facing=east,type=sticky,short=false]");
        var after = new LinkedHashMap<>(intent.getAfter());
        after.put(position(base), new MovementIntent.State(extended.getAsString(), null));
        after.put(position(source), new MovementIntent.State(head.getAsString(), null));
        journal.begin(chunk, new MovementIntent(before, after));
        base.setBlockData(extended, false);
        source.setBlockData(head, false);
        target.setType(Material.STONE, false);
        var live = base.getBlockData().getAsString();
        fixture.check(journal.extending(position(base), position(source), live), "fresh extension " + fault);

        int[] removes = {0};
        var wrapped = BatchFaults.interceptChunk(chunk, (op, key, done) -> {
            if (!done && op.equals("remove")) {
                removes[0]++;
                if (fault == Fault.BEFORE) throw new IllegalStateException("controlled extension removal");
            }
        }, key -> fault == Fault.SILENT);
        journal.settleLoaded(wrapped, 20);
        boolean first = journal.extending(position(base), position(source), live);
        var event = new BlockPistonRetractEvent(base, List.of(), BlockFace.EAST);
        event.callEvent();
        journal.settleLoaded(wrapped, 21);
        boolean second = journal.extending(position(base), position(source), live);
        fixture.check(removes[0] == 2 && journal.contains(position(base)) && journal.contains(position(source))
            && journal.contains(position(target)) && fixture.empty(source) && fixture.marked(target, "stone")
            && fixture.journalCount(source.getX(), source.getZ()) == 1, "extension held through two retries " + fault);
        fixture.plugin.getLogger().info("RETIRE " + fault + " extending=" + first + "," + second
            + " emptyCancelled=" + event.isCancelled());
        journal.retry(new ServerTickEndEvent(22, 1, 1));
        fixture.check(!journal.contains(position(base)) && !journal.contains(position(source))
            && !journal.contains(position(target)) && fixture.journalCount(source.getX(), source.getZ()) == 0
            && fixture.empty(source) && fixture.marked(target, "stone")
            && "untouched".equals(data.get(foreign, STRING)), "extension retired on next tick " + fault);
        data.remove(BlockMarkFixture.key(target));
        target.setType(Material.AIR, false);
        source.setType(Material.AIR, false);
        base.setType(Material.AIR, false);
        return !first && !second && event.isCancelled();
    }

    private void exercise(Fault fault) {
        var chunk = source.getChunk();
        var data = chunk.getPersistentDataContainer();
        source.setType(Material.STONE, false);
        fixture.mark(source);
        journal.begin(chunk, intent);
        var keys = data.getKeys().stream().filter(k -> k.toString().startsWith("sharecontrol:movement_")).toList();
        fixture.check(keys.size() == 1, "one journal before " + fault);
        var key = keys.getFirst();
        var original = MovementCodec.INSTANCE.encode(intent);
        var replacement = MovementCodec.INSTANCE.encode(new MovementIntent(intent.getAfter(), intent.getBefore()));
        source.setType(Material.AIR, false);
        target.setType(Material.STONE, false);

        int[] removes = {0};
        var wrapped = BatchFaults.interceptChunk(chunk, (op, requested, after) -> {
            if (!key.equals(requested)) throw new AssertionError("unexpected journal key " + requested);
            if (op.equals("remove")) {
                if (!after) removes[0]++;
                if ((!after && fault == Fault.BEFORE) || (after && fault == Fault.AFTER)) {
                    throw new IllegalStateException("controlled journal removal " + fault);
                }
                if (after && fault == Fault.REFILLED) data.set(key, BYTE_ARRAY, replacement);
                if (after && fault == Fault.REFILLED_TYPE) data.set(key, STRING, "new type");
            } else if (!after && removes[0] > 0 && fault == Fault.UNREADABLE) {
                throw new IllegalStateException("controlled absence read");
            } else if (!after && fixture.marked(target, "stone")) {
                // Replace the intent between applying the transfer and the final ownership check.
                if (fault == Fault.REPLACED) data.set(key, BYTE_ARRAY, replacement);
                if (fault == Fault.WRONG_TYPE) data.set(key, STRING, "new type");
            }
        }, requested -> fault == Fault.SILENT);
        journal.settleLoaded(wrapped, 20);

        boolean replaced = fault == Fault.REPLACED || fault == Fault.WRONG_TYPE;
        boolean changed = replaced || fault == Fault.REFILLED || fault == Fault.REFILLED_TYPE;
        boolean released = fault == Fault.NONE || fault == Fault.AFTER;
        boolean quarantine = changed || fault == Fault.UNREADABLE;
        var neighbor = position(source.getRelative(0, 1, 0));
        fixture.check(removes[0] == (replaced ? 0 : 1) && journal.contains(position(source)) == !released
            && journal.contains(position(target)) == !released && journal.contains(neighbor) == quarantine
            && fixture.empty(source) && fixture.marked(target, "stone"), "journal retirement guards " + fault);
        if (fault == Fault.WRONG_TYPE || fault == Fault.REFILLED_TYPE) {
            fixture.check("new type".equals(data.get(key, STRING)), "foreign type survives");
        } else if (released || fault == Fault.UNREADABLE) {
            fixture.check(!data.has(key), "removed intent " + fault);
        } else {
            fixture.check(Arrays.equals(changed ? replacement : original, data.get(key, BYTE_ARRAY)),
                "retained exact journal " + fault);
        }

        if (fault == Fault.SILENT) {
            for (int tick = 21; tick < 40; tick++) journal.settleLoaded(wrapped, tick);
            journal.settleLoaded(wrapped, 41);
            fixture.check(removes[0] == 20 && journal.contains(position(source)) && journal.contains(position(target))
                && Arrays.equals(original, data.get(key, BYTE_ARRAY)), "retirement backs off after twenty attempts");
        }
        if (quarantine) {
            var frozen = BatchFaults.interceptChunk(chunk, (op, requested, after) -> {
                throw new AssertionError("quarantined journal touched " + requested + " via " + op);
            }, requested -> false);
            journal.settleLoaded(frozen, 40);
            journal.retry(new ServerTickEndEvent(40, 1, 1));
            fixture.check(journal.contains(neighbor), "quarantine until reload " + fault);
            if (changed) data.set(key, BYTE_ARRAY, original); // Operator restores the verified intent.
            journal.onLoad(new ChunkLoadEvent(chunk, false));
        }
        journal.retry(new ServerTickEndEvent(60, 1, 1));
        fixture.check(!data.has(key) && !journal.contains(position(source)) && !journal.contains(position(target))
            && !journal.contains(neighbor) && "untouched".equals(data.get(foreign, STRING))
            && fixture.empty(source) && fixture.marked(target, "stone"), "journal retirement recovered " + fault);
        data.remove(BlockMarkFixture.key(target));
        target.setType(Material.AIR, false);
    }
}
