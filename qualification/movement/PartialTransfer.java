// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.HandlerList;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.plugin.java.JavaPlugin;
import qualification.BatchFaults;
import qualification.BlockMarkFixture;
import ru.h1karo.sharecontrol.core.blocks.BlockPosition;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark;
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.*;
import static org.bukkit.persistence.PersistentDataType.BYTE_ARRAY;
import static ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt.position;

/** A second lane isolates a partial PDC transfer from the interrupted physical piston. */
final class PartialTransfer {
    private final MovementFixture fixture;
    private final JavaPlugin plugin;
    private final byte[] newer;
    private static final int X = 516, Z = 516;

    static PartialTransfer prepare(MovementFixture fixture) {
        var plugin = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
        return new PartialTransfer(fixture, plugin, fixture.revisedRecord("stone", 2, 103));
    }

    private PartialTransfer(MovementFixture fixture, JavaPlugin plugin, byte[] newer) {
        this.fixture = fixture;
        this.plugin = plugin;
        this.newer = newer;
    }

    private Block source() { return fixture.lane(X, Z); }
    private Block target() { return fixture.lane(X + 1, Z); }

    private MovementIntent intent() {
        var mark = new BlockMark("stone", new BlockAttribution(new UUID(1, 2)), null);
        var stone = new MovementIntent.State("minecraft:stone", mark);
        var air = new MovementIntent.State("minecraft:air", null);
        var before = new LinkedHashMap<BlockPosition, MovementIntent.State>();
        before.put(position(source()), stone);
        before.put(position(target()), air);
        return new MovementIntent(before, Map.of(position(source()), air, position(target()), stone));
    }

    private MovementJournal journal() {
        return HandlerList.getRegisteredListeners(plugin).stream().map(r -> r.getListener())
            .filter(MovementJournal.class::isInstance).map(MovementJournal.class::cast).findFirst().orElseThrow();
    }

    void interrupt(Runnable done) {
        var from = source();
        var to = target();
        new JournalCallbacks(fixture, journal(), from, to, intent()).run();
        new JournalRetirement(fixture, journal(), from, to, intent()).run();
        fixture.check(from.isEmpty() && to.isEmpty() && fixture.empty(from) && fixture.empty(to), "unused transfer lane");
        from.setType(Material.STONE, false);
        fixture.mark(from);
        var intent = intent();
        journal().begin(from.getChunk(), intent);
        from.setType(Material.AIR, false);
        to.setType(Material.STONE, false);
        var fault = new IllegalStateException("partial transfer");
        var batches = BatchFaults.intercept(plugin, from.getChunk(), (op, key, after) -> {
            if (!BlockMarkFixture.key(from).equals(key)) return;
            if ((op.equals("remove") && after) || (op.equals("set") && !after)) throw fault;
        });
        var live = Map.of(position(from), "minecraft:air", position(to), "minecraft:stone");
        try {
            new SettleBlockMovement(batches).reconcile(intent, live);
            throw new AssertionError("partial transfer reported success");
        } catch (BlockMarkBatchWriteException failure) {
            fixture.check(failure.getGuarantee() == BlockMarkBatchWriteException.Guarantee.UNCONFIRMED &&
                failure.getCause() == fault && fixture.empty(from) && fixture.empty(to), "source cleared before fault");
        }
        fixture.later(40, () -> awaitUnload(10, done));
    }

    private void awaitUnload(int remaining, Runnable done) {
        if (fixture.world.isChunkLoaded(X >> 4, Z >> 4)) {
            if (remaining == 0) throw new AssertionError("partial transfer chunk stayed loaded");
            fixture.world.unloadChunkRequest(X >> 4, Z >> 4);
            fixture.later(20, () -> awaitUnload(remaining - 1, done));
            return;
        }
        fixture.load(X, Z);
        verifyGuard("after unload");
        done.run();
    }

    private void verifyGuard(String phase) {
        var from = source();
        var to = target();
        var player = Bukkit.getOnlinePlayers().iterator().next();
        var event = new BlockBreakEvent(to, player);
        Bukkit.getPluginManager().callEvent(event);
        fixture.check(event.isCancelled() && from.isEmpty() && to.getType() == Material.STONE &&
            fixture.empty(from) && fixture.empty(to) && journal().contains(position(from)) &&
            journal().contains(position(to)) && exactJournal(), "partial transfer protected " + phase);
    }

    private boolean exactJournal() {
        var data = source().getChunk().getPersistentDataContainer();
        var keys = data.getKeys().stream().filter(k -> k.toString().startsWith("sharecontrol:movement_")).toList();
        if (keys.size() != 1 || !data.has(keys.getFirst(), BYTE_ARRAY)) return false;
        var bytes = data.get(keys.getFirst(), BYTE_ARRAY);
        return bytes.length >= 4 && java.nio.ByteBuffer.wrap(bytes).getInt() == 1
            && Arrays.equals(bytes, MovementCodec.INSTANCE.encode(intent()));
    }

    void resume(Runnable done) {
        fixture.load(X, Z);
        verifyGuard("after saved restart");
        fixture.put(target(), newer);
        fixture.check(Arrays.equals(newer, fixture.bytes(target())) && exactJournal() &&
            java.nio.ByteBuffer.wrap(newer).getInt(4) == 2, "v2 replacement alongside original v1 journal");
        fixture.later(25, () -> {
            fixture.check(Arrays.equals(newer, fixture.bytes(target())) && exactJournal() && fixture.empty(source()) &&
                journal().contains(position(target())), "retry preserves intervening revision and original intent");
            // Simulate operator repair to the complete original record set.
            target().getChunk().getPersistentDataContainer().remove(BlockMarkFixture.key(target()));
            fixture.put(source(), fixture.record("stone"));
            fixture.later(25, () -> finish(done));
        });
    }

    private void finish(Runnable done) {
        var center = target().getLocation();
        fixture.check(fixture.journalCount(X, Z) == 0 && !journal().contains(position(target())) &&
            fixture.empty(source()) && fixture.marked(target(), "stone") && target().getType() == Material.STONE &&
            fixture.itemCount(center, 3, Material.COBBLESTONE) == 0 && fixture.xpCount(center, 3) == 0,
            "repaired partial transfer settles once without rewards");
        done.run();
    }
}
