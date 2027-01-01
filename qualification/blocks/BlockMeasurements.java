// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import qualification.BlockMarkFixture;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class BlockMeasurements implements Listener {
    private final BlockFixture fixture;
    private int benchmarkOrdinaryBytes;
    private int benchmarkDenseBytes;
    private Map<String, String> expectedDenseMarks;
    private int stableDenseBytes;
    private Map<String, String> stableDenseMarks;
    private int unload32;
    private int unload33;
    private int unload35;

    BlockMeasurements(BlockFixture fixture) {
        this.fixture = fixture;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeUnload(ChunkUnloadEvent event) {
        if (event.getWorld() != fixture.world) {
            return;
        }

        int x = event.getChunk().getX();
        int z = event.getChunk().getZ();
        if (z == 32 && x == 32) {
            unload32++;
        }

        if (z == 32 && x == 33) {
            unload33++;
        }

        if (z == 32 && x == 35) {
            unload35++;
        }
    }

    void seedPerformanceWorld() {
        for (int x = 512; x < 544; x++) {
            for (int z = 512; z < 528; z++) {
                Block target = fixture.block(x, z);
                target.setType(Material.STONE, false);
                if (x >= 528) {
                    fixture.seed(target);
                }
            }
        }

        // Generate and save the empty comparison chunk before the measured restart.
        fixture.world.getChunkAt(34, 32);
        for (int x = 560; x < 576; x++) {
            for (int z = 512; z < 528; z++) {
                Block target = fixture.block(x, z);
                target.setType(Material.STONE, false);
                fixture.seed(target);
            }
        }
    }

    void preparePerformance(String phase) {
        fixture.check(Bukkit.getPluginManager().isPluginEnabled("ShareControl") == phase.equals("performance"),
            "expected ShareControl state " + phase);
        fixture.modes(GameMode.CREATIVE, GameMode.SURVIVAL);
        fixture.later(20, () -> {
            fixture.check(!fixture.world.isChunkLoaded(34, 32) && !fixture.world.isChunkLoaded(32, 32) && !fixture.world.isChunkLoaded(33, 32)
                && !fixture.world.isChunkLoaded(35, 32),
                "comparison chunks start cold " + phase);
            long start = System.nanoTime();
            fixture.world.getChunkAt(34, 32);
            long emptyNanos = System.nanoTime() - start;
            int emptyBytes = chunkPdcBytes(34);
            fixture.check(chunkMarkCount(34) == 0, "cold empty chunk has no marks " + phase);
            start = System.nanoTime();
            fixture.world.getChunkAt(32, 32);
            long ordinaryLoad = System.nanoTime() - start;
            start = System.nanoTime();
            fixture.world.getChunkAt(33, 32);
            long denseLoad = System.nanoTime() - start;
            boolean stableAlreadyLoaded = fixture.world.isChunkLoaded(35, 32);
            start = System.nanoTime();
            fixture.world.getChunkAt(35, 32);
            long stableLoad = System.nanoTime() - start;
            checkInitialMarks(phase);
            fixture.plugin.getLogger().info("BLOCK METRIC " + phase + " cold_empty_ns=" + emptyNanos
                + " cold_ordinary_load_ns=" + ordinaryLoad + " cold_dense_load_ns=" + denseLoad
                + " stable_dense_load_ns=" + stableLoad + " stable_already_loaded=" + stableAlreadyLoaded
                + " stable_dense_pdc_bytes=" + stableDenseBytes
                + " empty_pdc_bytes=" + emptyBytes + " ordinary_pdc_bytes=" + chunkPdcBytes(32)
                + " dense_pdc_bytes=" + chunkPdcBytes(33));
            fixture.forceArea(512, 543, 512, 527);
            performanceBatch(phase, 0);
        });
    }

    private void checkInitialMarks(String phase) {
        var observedStableMarks = readChunkMarks(35);
        stableDenseBytes = chunkPdcBytes(35);
        fixture.check(observedStableMarks.size() == 256, "unchanged dense chunk has 256 marks " + phase);
        String seed = HexFormat.of().formatHex(BlockMarkFixture.v1("stone", fixture.builder.getUniqueId()));
        stableDenseMarks = expectedMarks(35, seed);
        expectedDenseMarks = expectedMarks(33, seed);
        fixture.check(stableDenseMarks.equals(observedStableMarks), "original marks in chunk 35 " + phase);
        fixture.check(chunkMarkCount(32) == 0 && expectedDenseMarks.equals(readChunkMarks(33)),
            "initial ordinary and dense marks " + phase);
    }

    private Map<String, String> expectedMarks(int cx, String seed) {
        Map<String, String> marks = new TreeMap<>();
        for (int x = cx * 16; x < cx * 16 + 16; x++) {
            for (int z = 512; z < 528; z++) {
                marks.put(BlockMarkFixture.key(fixture.block(x, z)).toString(), seed);
            }
        }
        return marks;
    }

    private int chunkPdcBytes(int cx) {
        try {
            return fixture.world.getChunkAt(cx, 32).getPersistentDataContainer().serializeToBytes().length;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private long chunkMarkCount(int cx) {
        return fixture.world.getChunkAt(cx, 32).getPersistentDataContainer().getKeys().stream()
            .filter(BlockMarkFixture::isMark)
            .count();
    }

    private Map<String, String> readChunkMarks(int cx) {
        var data = fixture.world.getChunkAt(cx, 32).getPersistentDataContainer();
        Map<String, String> marks = new TreeMap<>();
        for (var key : data.getKeys()) {
            if (BlockMarkFixture.isMark(key)) {
                byte[] bytes = data.get(key, PersistentDataType.BYTE_ARRAY);
                if (bytes == null) {
                    throw new AssertionError("Unreadable mark " + key);
                }

                marks.put(key.toString(), HexFormat.of().formatHex(bytes));
            }
        }

        return marks;
    }

    private void performanceBatch(String phase, int batch) {
        fixture.miner.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
        fixture.builder.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
        long start = System.nanoTime();
        int ordinary = 0;
        for (int x=512+4*batch; x<516+4*batch; x++) {
            for (int z=512; z<528; z++) {
                if (fixture.miner.breakBlock(fixture.block(x, z))) {
                    ordinary++;
                }
            }
        }

        long ordinaryNanos = System.nanoTime() - start;
        start = System.nanoTime();
        int dense = 0;
        for (int x=528+4*batch; x<532+4*batch; x++) {
            for (int z=512; z<528; z++) {
                if (fixture.builder.breakBlock(fixture.block(x, z))) {
                    dense++;
                }
            }
        }

        long denseNanos = System.nanoTime() - start;
        fixture.check(ordinary == 64 && dense == 64, "ordinary and dense workload " + phase + "/" + batch);
        fixture.later(5, () -> settleBatch(phase, batch, ordinaryNanos, denseNanos));
    }

    private void settleBatch(String phase, int batch, long ordinaryNanos, long denseNanos) {
        if (phase.equals("performance")) {
            for (int x = 528 + 4 * batch; x < 532 + 4 * batch; x++) {
                for (int z = 512; z < 528; z++) {
                    expectedDenseMarks.remove(BlockMarkFixture.key(fixture.block(x, z)).toString());
                }
            }
        }
        fixture.check(expectedDenseMarks.equals(readChunkMarks(33)), "settled dense marks " + phase + "/" + batch);
        fixture.check(chunkMarkCount(32) == 0, "ordinary chunk remains unmarked " + phase + "/" + batch);
        benchmarkOrdinaryBytes = chunkPdcBytes(32);
        benchmarkDenseBytes = chunkPdcBytes(33);
        fixture.plugin.getLogger().info("BLOCK METRIC " + phase + " batch=" + batch + " ordinary_64_ns=" + ordinaryNanos
            + " dense_64_ns=" + denseNanos + " ordinary_pdc_bytes=" + benchmarkOrdinaryBytes
            + " dense_pdc_bytes=" + benchmarkDenseBytes + " dense_marks=" + expectedDenseMarks.size()
            + " average_tick_ms=" + Bukkit.getAverageTickTime());
        fixture.world.getNearbyEntities(new Location(fixture.world, 528, 200, 520), 24, 8, 16).stream()
            .filter(entity -> entity instanceof Item || entity instanceof ExperienceOrb)
            .forEach(entity -> entity.remove());
        continueAfterBatch(phase, batch);
    }

    private void continueAfterBatch(String phase, int batch) {
        if (batch == 1) {
            fixture.releaseForcedChunks();
            unloadPerformance(phase, "midpoint", () -> {
                fixture.forceArea(512, 543, 512, 527);
                fixture.later(5, () -> performanceBatch(phase, batch + 1));
            });
        } else if (batch < 3) {
            fixture.later(5, () -> performanceBatch(phase, batch + 1));
        } else {
            fixture.releaseForcedChunks();
            fixture.returnToSpawn();
            fixture.later(100, () -> finalReload(phase, 0));
        }
    }

    private void finalReload(String phase, int cycle) {
        unloadPerformance(phase, Integer.toString(cycle), () -> {
            if (cycle < 2) {
                finalReload(phase, cycle + 1);
            } else {
                fixture.finish(phase);
            }
        });
    }

    private record Unloads(int ordinary, int dense, int stable) {}

    private void unloadPerformance(String phase, String cycle, Runnable next) {
        var before = new Unloads(unload32, unload33, unload35);
        fixture.world.getChunkAt(32, 32);
        fixture.world.getChunkAt(33, 32);
        fixture.world.getChunkAt(35, 32);
        fixture.later(40, () -> confirmPerformanceUnload(phase, cycle, before, 0, next));
    }

    private void confirmPerformanceUnload(String phase, String cycle, Unloads before, int attempt, Runnable next) {
        boolean done = !fixture.world.isChunkLoaded(32, 32) && !fixture.world.isChunkLoaded(33, 32)
            && !fixture.world.isChunkLoaded(35, 32) && unload32 > before.ordinary()
            && unload33 > before.dense() && unload35 > before.stable();
        if (!done) {
            if (attempt >= 10) {
                throw new AssertionError("performance chunks did not unload " + phase + "/" + cycle);
            }
            for (int cx : new int[]{32, 33, 35}) {
                if (fixture.world.isChunkLoaded(cx, 32)) {
                    fixture.world.unloadChunkRequest(cx, 32);
                }
            }
            fixture.later(20, () -> confirmPerformanceUnload(phase, cycle, before, attempt + 1, next));
            return;
        }

        checkReload(phase, cycle);
        next.run();
    }

    private void checkReload(String phase, String cycle) {
        fixture.check(true, "performance chunks unloaded " + phase + " " + cycle);
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long maxTick = Arrays.stream(Bukkit.getTickTimes()).max().orElse(0);
        fixture.plugin.getLogger().info("BLOCK METRIC " + phase + " unload_cycle=" + cycle + " heap_used=" + heap.getUsed()
            + " average_tick_ms=" + Bukkit.getAverageTickTime() + " max_sample_tick_ns=" + maxTick);
        long ordinaryMarks = chunkMarkCount(32);
        var denseMarks = readChunkMarks(33);
        fixture.check(ordinaryMarks == 0 && expectedDenseMarks.equals(denseMarks),
            "saved marks after unload and reload " + phase + "/" + cycle);
        int ordinaryBytes = chunkPdcBytes(32);
        int denseBytes = chunkPdcBytes(33);
        int stableBytes = chunkPdcBytes(35);
        fixture.check(stableDenseMarks.equals(readChunkMarks(35)) && stableBytes == stableDenseBytes,
            "unchanged dense marks and PDC size survive reload " + phase + "/" + cycle);
        fixture.plugin.getLogger().info("BLOCK METRIC " + phase + " reload_cycle=" + cycle
            + " ordinary_pdc_bytes=" + ordinaryBytes + " dense_pdc_bytes=" + denseBytes
            + " stable_dense_pdc_bytes=" + stableBytes + " stable_dense_marks=" + stableDenseMarks.size()
            + " dense_marks=" + denseMarks.size() + " before_unload_bytes="
            + benchmarkOrdinaryBytes + "/" + benchmarkDenseBytes);
    }
}
