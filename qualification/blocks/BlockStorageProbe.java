// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import qualification.BlockMarkFixture;
import com.google.inject.Injector;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.event.HandlerList;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.blocks.BlockPosition;
import ru.h1karo.sharecontrol.core.blocks.marks.*;
import ru.h1karo.sharecontrol.core.blocks.marks.batch.*;
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult;
import ru.h1karo.sharecontrol.paper.blocks.BlockOriginLifecycle;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementCodec;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.ReservationException;
import ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt;

/** Exercise the installed modules in a separate enablement, without publishing another command. */
final class BlockStorageProbe {
    private static void require(boolean result, String operation) {
        if (!result) {
            throw new AssertionError(operation);
        }
    }

    static void checkEditConflicts(JavaPlugin plugin, Injector injector, Block target) {
        var marks = injector.getInstance(BlockMarks.class);
        var pending = injector.getInstance(PendingBlockChanges.class);
        var position = BlockPositionsKt.position(target);
        var data = target.getChunk().getPersistentDataContainer();
        var key = BlockMarkFixture.key(target);
        var original = data.get(key, PersistentDataType.BYTE_ARRAY);
        require(original != null, "saved ore record");
        var prior = (BlockMarkReadResult.Marked) marks.read(position, "diamond_ore");
        var present = new BlockMarks.Expected.Present(prior.getMark());
        var unchanged = new BlockMarkEdit.Mark(prior.getMark().getAttribution());
        expectEditConflict(BlockMarkConflictException.Reason.MATERIAL_CHANGED,
            () -> marks.editBlockMark(position, "stone", present, unchanged));
        expectEditConflict(BlockMarkConflictException.Reason.MARK_CHANGED,
            () -> marks.editBlockMark(position, "diamond_ore", BlockMarks.Expected.Absent.INSTANCE, unchanged));
        pending.reserve(List.of(target), () -> true);
        try {
            require(pending.contains(position), "ore reserved");
            expectEditConflict(BlockMarkConflictException.Reason.CHANGE_PENDING,
                () -> marks.editBlockMark(position, "diamond_ore", present, unchanged));
        } finally {
            pending.settle();
        }
        require(!pending.contains(position), "ore released");
        require(prior.equals(marks.read(position, "diamond_ore"))
            && Arrays.equals(original, data.get(key, PersistentDataType.BYTE_ARRAY)), "conflict changed the record");
        plugin.getLogger().info("BLOCK PASS live material, record and reservation conflicts before no-op");
    }

    private static void expectEditConflict(BlockMarkConflictException.Reason expected, Runnable action) {
        try {
            action.run();
            throw new AssertionError("missing conflict " + expected);
        } catch (BlockMarkConflictException conflict) {
            if (conflict.getReason() != expected) throw conflict;
        }
    }

    static void check(JavaPlugin plugin, Injector first, Block reference) throws Exception {
        BlockEnablement.checkOrder(plugin);
        var resolver = first.getInstance(ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemChecks.Resolver.class);
        BlockEnablement.checkStackAdapter(plugin, resolver.resolve());
        var world = reference.getWorld();
        Block left = world.getBlockAt(-17, world.getMaxHeight() - 2, -16);
        Block right = left.getRelative(1, 0, 0);
        var data = left.getChunk().getPersistentDataContainer();
        var key = new NamespacedKey(plugin, "movement_unreadable_probe");
        byte[] damaged = {0, 3, 5};
        require(!data.has(key) && left.isEmpty() && right.isEmpty(), "unused probe positions");
        exercisePartialStart(plugin, left);
        exerciseMarks(first, left, right);
        new BatchStorageProbe(plugin).run(left);
        exerciseJournal(plugin, left);
        failedConfirmation(plugin, left, false);
        failedConfirmation(plugin, left, true);
        data.set(key, PersistentDataType.BYTE_ARRAY, damaged);
        try {
            for (int attempt = 0; attempt < 3; attempt++) {
                exerciseLifecycle(plugin, left, right, attempt);
                require(Arrays.equals(damaged, data.get(key, PersistentDataType.BYTE_ARRAY)), "durable recovery bytes");
            }
        } finally {
            data.remove(key);
        }

        plugin.getLogger().info("BLOCK PASS Guice mark ports, tickets, failed attach, failed stop and re-enable");
    }

    private static void exercisePartialStart(JavaPlugin plugin, Block left) {
        var other = plugin.getServer().getWorlds().stream().filter(w -> w != left.getWorld()).findFirst().orElseThrow();
        var twin = other.getBlockAt(left.getX(), 64, left.getZ());
        var chunks = List.of(left.getChunk(), twin.getChunk());
        var fault = new IllegalStateException("placement resolution fault");
        int[] resolutions = {0};
        var injector = BlockEnablement.failResolutionOnce(plugin, fault, resolutions);
        var lifecycle = injector.getInstance(BlockOriginLifecycle.class);
        var pending = injector.getInstance(PendingBlockChanges.class);
        var original = Set.copyOf(HandlerList.getRegisteredListeners(plugin));
        int[] settled = {0};
        for (int attempt = 1; attempt <= 3; attempt++) {
            require(chunks.stream().noneMatch(c -> c.getPluginChunkTickets().contains(plugin)), "unused twin tickets");
            pending.reserve(List.of(left, twin), () -> {
                require(original.equals(Set.copyOf(HandlerList.getRegisteredListeners(plugin))), "detach before settlement");
                settled[0]++;
                return true;
            });
            require(chunks.stream().allMatch(c -> c.getPluginChunkTickets().contains(plugin)), "both worlds ticketed");
            try {
                lifecycle.start();
                require(attempt > 1 && HandlerList.getRegisteredListeners(plugin).size() > original.size(), "restart");
                lifecycle.stop();
            } catch (IllegalStateException failure) {
                if (attempt != 1 || failure != fault) throw failure;
            }
            require(resolutions[0] == attempt && settled[0] == attempt, "one resolution and settlement per start");
            require(chunks.stream().noneMatch(c -> c.getPluginChunkTickets().contains(plugin)), "both worlds released");
            require(original.equals(Set.copyOf(HandlerList.getRegisteredListeners(plugin))), "restored registrations");
        }
        plugin.getLogger().info("BLOCK PASS failed placement resolution, two worlds at same X/Z and repeated attachment");
    }

    private static void exerciseMarks(Injector injector, Block left, Block right) throws Exception {
        var single = injector.getInstance(BlockMarks.class);
        var batch = injector.getInstance(BlockMarkBatches.class);
        var a = BlockPositionsKt.position(left);
        var b = BlockPositionsKt.position(right);
        var owner = new BlockAttribution(UUID.randomUUID());
        var absent = BlockMarks.Expected.Absent.INSTANCE;
        var world = left.getWorld();
        var far = world.getBlockAt(-160001, left.getY(), 160000);
        var missing = BlockPositionsKt.position(far);
        require(!world.isChunkLoaded(-10001, 10000), "unloaded input");
        var piston = new org.bukkit.event.block.BlockPistonExtendEvent(far, List.of(), org.bukkit.block.BlockFace.WEST);
        org.bukkit.Bukkit.getPluginManager().callEvent(piston);
        require(piston.isCancelled() && !world.isChunkLoaded(-10001, 10000), "unloaded piston veto without load");
        require(single.read(missing, "air") == BlockMarkReadResult.Unavailable.INSTANCE, "single unavailable");
        var unavailable = new BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE);
        require(batch.readBatch(List.of(a, missing)).equals(unavailable), "batch unavailable");
        require(!world.isChunkLoaded(-10001, 10000), "unloaded chunk stays unloaded");

        for (var material : List.of(org.bukkit.Material.CHEST, org.bukkit.Material.PISTON)) {
            left.setType(material, false);
            String name = material.getKey().getKey();
            try {
                var result = single.editBlockMark(a, name, absent, new BlockMarkEdit.Mark(owner));
                require(result instanceof BlockMarkWriteResult.Changed, "single live shape");
                var written = ((BlockMarkWriteResult.Changed)result).getAfter();
                try {
                    single.editBlockMark(a, name, new BlockMarks.Expected.Present(written), BlockMarkEdit.Clear.INSTANCE);
                    throw new AssertionError("stored multipart shape was editable");
                } catch (BlockMarkConflictException conflict) {
                    require(conflict.getReason() == BlockMarkConflictException.Reason.MULTIPLE_POSITIONS,
                        "stored shape is conservative");
                }
                single.clearBlockMark(a, written);
            } finally {
                left.setType(org.bukkit.Material.AIR, false);
            }
        }

        single.recordPlacement(a, "air", owner, absent);
        var mark = ((BlockMarkReadResult.Marked) single.read(a, "air")).getMark();
        var both = ((BlockMarkBatchReadResult.Available) batch.readBatch(List.of(a, b))).getSnapshot();
        require(!both.getCanWrite() && mark.equals(both.getMarks().get(a)) && both.getMarks().get(b) == null,
            "cross-chunk grouping and single write");
        var clear = new BlockMarkBatchChange("air", null);
        var move = new BlockMarkBatchChange("air", mark);
        require(batch.writeBatch(both, Map.of(a, clear, b, move)).equals(
            new BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CROSS_CHUNK_WRITE)), "cross-chunk refusal");
        var one = ((BlockMarkBatchReadResult.Available) batch.readBatch(List.of(a))).getSnapshot();
        require(batch.writeBatch(one, Map.of(a, clear)) == BlockMarkBatchWriteResult.Applied.INSTANCE &&
            single.read(a, "air") == BlockMarkReadResult.Unmarked.INSTANCE, "batch write visible to single");
        require(batch.writeBatch(one, Map.of(a, move)).equals(
            new BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CONFLICTING_MARK)), "stale snapshot");
        require(single.read(b, "air") == BlockMarkReadResult.Unmarked.INSTANCE, "neighbor untouched");
        var unknown = BlockMarkFixture.key(left);
        var data = left.getChunk().getPersistentDataContainer();
        data.set(unknown, PersistentDataType.BYTE_ARRAY, new byte[]{42});
        try {
            require(single.read(a, "air") == BlockMarkReadResult.Unavailable.INSTANCE &&
                batch.readBatch(List.of(a, b)).equals(new BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)),
                "unreadable record blocks both ports");
        } finally {
            data.remove(unknown);
        }
    }

    private static void expectConflict(PendingBlockChanges pending, Block block) {
        try {
            pending.reserve(List.of(block), () -> true);
            throw new AssertionError("reservation bypassed journal");
        } catch (ReservationException.Conflict expected) {
            require(pending.contains(block), "journal still owns the position");
        }
    }

    private static MovementJournal activeJournal(JavaPlugin plugin, BlockPosition position) {
        return HandlerList.getRegisteredListeners(plugin).stream()
                .map(registration -> registration.getListener())
                .filter(MovementJournal.class::isInstance).map(MovementJournal.class::cast)
                .filter(candidate -> candidate.contains(position)).findFirst().orElseThrow();
    }

    private static void exerciseJournal(JavaPlugin plugin, Block block) throws Exception {
        var injector = BlockEnablement.assemble(plugin);
        var lifecycle = injector.getInstance(BlockOriginLifecycle.class);
        var pending = injector.getInstance(PendingBlockChanges.class);
        var data = block.getChunk().getPersistentDataContainer();
        var position = BlockPositionsKt.position(block);
        var neighbor = BlockPositionsKt.position(block.getRelative(0, -1, 0));
        var before = new MovementIntent.State("minecraft:stone", null);
        var owner = new BlockAttribution(UUID.randomUUID());
        var mark = new BlockMark("air", owner, UUID.randomUUID());
        var after = new MovementIntent.State("minecraft:air", mark);
        var intent = new MovementIntent(Map.of(position, before), Map.of(position, after));
        var key = new NamespacedKey(plugin, "movement_changed_probe");
        var type = PersistentDataType.BYTE_ARRAY;
        var original = MovementCodec.INSTANCE.encode(intent);
        var changed = new byte[]{12, 34};
        require(!data.has(key), "unused journal key");
        data.set(key, type, original);
        try {
            lifecycle.start();
            var journal = activeJournal(plugin, position);
            require(!pending.contains(neighbor), "journal does not cover neighbor");
            expectConflict(pending, block);
            try {
                journal.begin(block.getChunk(), intent);
                throw new AssertionError("journal accepted an overlapping reservation");
            } catch (MovementJournal.BeginFailure.Conflict expected) {
                require(!pending.contains(neighbor), "conflict does not quarantine the chunk");
            }
            data.set(key, type, changed);
            journal.retry(new com.destroystokyo.paper.event.server.ServerTickEndEvent(20, 1, 1));
            require(Arrays.equals(changed, data.get(key, type)) && pending.contains(neighbor) &&
                injector.getInstance(BlockMarks.class).read(position, "air") == BlockMarkReadResult.Unmarked.INSTANCE,
                "changed journal stops settlement and guards whole chunk");
            lifecycle.stop();
            data.set(key, type, original);
            lifecycle.start();
            journal = activeJournal(plugin, position);
            journal.retry(new com.destroystokyo.paper.event.server.ServerTickEndEvent(40, 1, 1));
            var single = injector.getInstance(BlockMarks.class);
            require(!data.has(key) && !pending.contains(position) &&
                single.read(position, "air").equals(new BlockMarkReadResult.Marked(mark)),
                "journal settles its own guarded batch before retirement");
            single.clearBlockMark(position, mark);
        } finally {
            lifecycle.stop();
            data.remove(key);
        }
    }

    // Forward to the real chunk store. Fail after set or return different bytes on the confirming read.
    private static void failedConfirmation(JavaPlugin plugin, Block block, boolean throwAfterSet) throws Exception {
        var injector = BlockEnablement.assemble(plugin);
        var journal = injector.getInstance(MovementJournal.class);
        var chunk = block.getChunk();
        var data = chunk.getPersistentDataContainer();
        var position = BlockPositionsKt.position(block);
        var neighbor = BlockPositionsKt.position(block.getRelative(0, -1, 0));
        var state = new MovementIntent.State("minecraft:air", null);
        var intent = new MovementIntent(Map.of(position, state), Map.of(position, state));
        var injected = new IllegalStateException("probe after movement write");
        var key = new java.util.concurrent.atomic.AtomicReference<NamespacedKey>();
        var store = org.bukkit.persistence.PersistentDataContainer.class;
        var fault = java.lang.reflect.Proxy.newProxyInstance(store.getClassLoader(), new Class<?>[]{store},
            (proxy, method, args) -> {
                if (method.getName().equals("get")) return new byte[]{1};
                var result = method.invoke(data, args);
                if (method.getName().equals("set")) {
                    key.set((NamespacedKey) args[0]);
                    if (throwAfterSet) throw injected;
                }
                return result;
            });
        var type = org.bukkit.Chunk.class;
        var input = (org.bukkit.Chunk) java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(),
            new Class<?>[]{type}, (proxy, method, args) ->
                method.getName().equals("getPersistentDataContainer") ? fault : method.invoke(chunk, args));
        journal.start();
        try {
            try {
                journal.begin(input, intent);
                throw new AssertionError("unconfirmed write authorized movement");
            } catch (MovementJournal.BeginFailure.Unconfirmed expected) {
                require(!throwAfterSet, "unexpected readback failure");
            } catch (MovementJournal.BeginFailure.Storage failure) {
                require(throwAfterSet && failure.getCause() == injected, "storage cause survives");
            }
            require(journal.contains(position) && journal.contains(neighbor) == throwAfterSet,
                "unconfirmed entry guards its positions, storage exception guards chunk");
            require(Arrays.equals(MovementCodec.INSTANCE.encode(intent), data.get(key.get(), PersistentDataType.BYTE_ARRAY)),
                "failed confirmation retains the actual bytes");
            journal.stop();
            require(!journal.contains(position), "stop releases live guard");
            journal.start();
            require(journal.contains(position) && !journal.contains(neighbor), "reload reads the retained entry");
            journal.retry(new com.destroystokyo.paper.event.server.ServerTickEndEvent(60, 1, 1));
            require(!data.has(key.get()) && !journal.contains(position), "confirmed cancellation retires after restart");
            key.set(null);
            checkPistonCancellation(plugin, injector, block, input, key);
            plugin.getLogger().info("BLOCK PASS journal confirmation throwAfterSet=" + throwAfterSet);
        } finally {
            journal.stop();
            if (key.get() != null) data.remove(key.get());
        }
    }

    // Drive both piston phases against the same faulty store without moving a real actuator.
    private static void checkPistonCancellation(JavaPlugin plugin, Injector injector, Block corner,
            org.bukkit.Chunk input, java.util.concurrent.atomic.AtomicReference<NamespacedKey> key) throws Exception {
        var policy = new ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader().read(
            java.nio.file.Files.readString(plugin.getDataFolder().toPath().resolve("config.yml")));
        var movement = new ru.h1karo.sharecontrol.paper.blocks.movement.PistonMovement(
            injector.getInstance(BlockMarkBatches.class), injector.getInstance(PendingBlockChanges.class),
            injector.getInstance(MovementJournal.class), () -> policy, plugin.getLogger());
        var base = corner.getRelative(-10, -1, 6);
        var east = org.bukkit.block.BlockFace.EAST;
        var source = base.getRelative(east);
        var target = source.getRelative(east);
        require(base.isEmpty() && source.isEmpty() && target.isEmpty(), "unused piston lane");
        var data = (org.bukkit.block.data.type.Piston) org.bukkit.Material.PISTON.createBlockData();
        data.setFacing(east);
        var block = (Block) java.lang.reflect.Proxy.newProxyInstance(Block.class.getClassLoader(),
            new Class<?>[]{Block.class}, (proxy, method, args) -> {
                if (method.getName().equals("getChunk")) return input;
                if (method.getName().equals("equals") && args[0] == proxy) return true;
                return method.invoke(base, args);
            });
        var marks = injector.getInstance(BlockMarks.class);
        var position = BlockPositionsKt.position(source);
        base.setBlockData(data, false);
        source.setType(org.bukkit.Material.STONE, false);
        try {
            marks.recordPlacement(position, "stone", new BlockAttribution(UUID.randomUUID()), BlockMarks.Expected.Absent.INSTANCE);
            var prior = (BlockMarkReadResult.Marked) marks.read(position, "stone");
            var event = new org.bukkit.event.block.BlockPistonExtendEvent(block, List.of(source), east);
            movement.capture(event, event.getBlocks());
            require(!event.isCancelled() && key.get() == null, "capture admits marked piston without writing");
            movement.finish(event, event.getBlocks());
            require(event.isCancelled() && key.get() != null && prior.equals(marks.read(position, "stone"))
                && target.isEmpty(), "failed final write vetoes piston without moving the mark");
            injector.getInstance(MovementJournal.class).stop();
            marks.clearBlockMark(position, prior.getMark());
        } finally {
            source.setType(org.bukkit.Material.AIR, false);
            base.setType(org.bukkit.Material.AIR, false);
        }
    }

    private static void exerciseLifecycle(JavaPlugin plugin, Block left, Block right, int attempt) throws Exception {
        var guarded = left.getRelative(0, -1, 0);
        var position = BlockPositionsKt.position(guarded);
        var attach = new IllegalStateException("registration fault");
        var injector = attempt == 0 ? BlockEnablement.failAfterRegistration(plugin, position, attach)
            : BlockEnablement.assemble(plugin);
        var lifecycle = injector.getInstance(BlockOriginLifecycle.class);
        var pending = injector.getInstance(PendingBlockChanges.class);
        var lookup = injector.getInstance(PendingBlockLookup.class);
        var stop = new IllegalStateException("settlement fault");
        var handlers = Set.copyOf(HandlerList.getRegisteredListeners(plugin));
        require(!lookup.contains(position) && !left.getChunk().getPluginChunkTickets().contains(plugin) &&
            !right.getChunk().getPluginChunkTickets().contains(plugin),
            "assembly before journal scan");
        boolean[] settled = {false};
        pending.reserve(List.of(left, right), () -> {
            require(lookup.contains(position) && Set.copyOf(HandlerList.getRegisteredListeners(plugin)).equals(handlers),
                "journal protects settlement after listener removal");
            settled[0] = true;
            if (attempt < 2) {
                throw stop;
            }

            return true;
        });
        require(lookup.contains(BlockPositionsKt.position(left)) && !lookup.contains(position), "local occupancy");
        require(left.getChunk().getPluginChunkTickets().contains(plugin) &&
            right.getChunk().getPluginChunkTickets().contains(plugin), "local tickets");

        try {
            lifecycle.start();
            expectConflict(pending, guarded);
            require(attempt != 0 && lookup.contains(position),
                "journal-only reservation refused");
            require(HandlerList.getRegisteredListeners(plugin).size() > handlers.size(), "installed handlers");
            var marks = injector.getInstance(BlockMarks.class);
            try {
                marks.editBlockMark(position, "air", BlockMarks.Expected.Absent.INSTANCE, BlockMarkEdit.Clear.INSTANCE);
                throw new AssertionError("manual edit bypassed journal");
            } catch (BlockMarkConflictException conflict) {
                require(conflict.getReason() == BlockMarkConflictException.Reason.CHANGE_PENDING, "pending before no-op");
            }

            lifecycle.stop();
            require(attempt == 2, "missing stop failure");
        } catch (IllegalStateException failure) {
            if (attempt == 0 && failure == attach) {
                require(Arrays.asList(failure.getSuppressed()).contains(stop), "suppressed cleanup");
            } else if (attempt != 1 || failure != stop) {
                throw failure;
            }
        }

        require(Set.copyOf(HandlerList.getRegisteredListeners(plugin)).equals(handlers), "original registrations restored");
        require(settled[0] && !lookup.contains(position) && !lookup.contains(BlockPositionsKt.position(right)),
            "detached state");
        require(!left.getChunk().getPluginChunkTickets().contains(plugin) &&
            !right.getChunk().getPluginChunkTickets().contains(plugin), "released tickets");
    }
}
