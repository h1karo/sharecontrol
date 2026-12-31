// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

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
    private long benchmarkMarks;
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
            stableDenseMarks = readChunkMarks(35);
            stableDenseBytes = chunkPdcBytes(35);
            fixture.check(stableDenseMarks.size() == 256, "unchanged dense chunk has 256 marks " + phase);
            fixture.check(chunkMarkCount(32) == 0 && chunkMarkCount(33) == 256, "initial chunk mark counts " + phase);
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

    private int chunkPdcBytes(int cx) {
        try {
            return fixture.world.getChunkAt(cx, 32).getPersistentDataContainer().serializeToBytes().length;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private long chunkMarkCount(int cx) {
        return fixture.world.getChunkAt(cx, 32).getPersistentDataContainer().getKeys().stream()
            .filter(key -> key.getNamespace().equals("sharecontrol") && key.getKey().startsWith("block_mark_"))
            .count();
    }

    private Map<String, String> readChunkMarks(int cx) {
        var data = fixture.world.getChunkAt(cx, 32).getPersistentDataContainer();
        Map<String, String> marks = new TreeMap<>();
        for (var key : data.getKeys()) {
            if (key.getNamespace().equals("sharecontrol") && key.getKey().startsWith("block_mark_")) {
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
        fixture.later(5, () -> {
            boolean candidate = Bukkit.getPluginManager().isPluginEnabled("ShareControl");
            long expectedMarks = candidate ? 256 - 64 * (batch + 1) : 256;
            fixture.check(chunkMarkCount(33) == expectedMarks, "settled dense marks " + phase + "/" + batch);
            fixture.check(chunkMarkCount(32) == 0, "ordinary chunk remains unmarked " + phase + "/" + batch);
            benchmarkOrdinaryBytes = chunkPdcBytes(32);
            benchmarkDenseBytes = chunkPdcBytes(33);
            benchmarkMarks = expectedMarks;
            fixture.plugin.getLogger().info("BLOCK METRIC " + phase + " batch=" + batch + " ordinary_64_ns=" + ordinaryNanos
                + " dense_64_ns=" + denseNanos + " ordinary_pdc_bytes=" + benchmarkOrdinaryBytes
                + " dense_pdc_bytes=" + benchmarkDenseBytes + " dense_marks=" + expectedMarks
                + " average_tick_ms=" + Bukkit.getAverageTickTime());
            fixture.world.getNearbyEntities(new Location(fixture.world, 528, 200, 520), 24, 8, 16).stream()
                .filter(entity -> entity instanceof Item || entity instanceof ExperienceOrb)
                .forEach(entity -> entity.remove());
            if (batch < 3) {
                fixture.later(5, () -> performanceBatch(phase, batch + 1));
            } else {
                fixture.releaseForcedChunks();
                fixture.returnToSpawn();
                fixture.later(100, () -> unloadPerformance(phase, 0));
            }
        });
    }

    private void unloadPerformance(String phase, int cycle) {
        int before32 = unload32;
        int before33 = unload33;
        int before35 = unload35;
        fixture.world.getChunkAt(32, 32);
        fixture.world.getChunkAt(33, 32);
        fixture.world.getChunkAt(35, 32);
        fixture.later(40, () -> confirmPerformanceUnload(phase, cycle, before32, before33, before35, 0));
    }

    private void confirmPerformanceUnload(String phase, int cycle, int before32, int before33, int before35, int attempt) {
        boolean done = !fixture.world.isChunkLoaded(32, 32) && !fixture.world.isChunkLoaded(33, 32) && !fixture.world.isChunkLoaded(35, 32)
            && unload32 > before32 && unload33 > before33 && unload35 > before35;
        if (!done) {
            if (fixture.world.isChunkLoaded(32, 32)) {
                fixture.world.unloadChunkRequest(32, 32);
            }

            if (fixture.world.isChunkLoaded(33, 32)) {
                fixture.world.unloadChunkRequest(33, 32);
            }

            if (fixture.world.isChunkLoaded(35, 32)) {
                fixture.world.unloadChunkRequest(35, 32);
            }

            if (attempt >= 10) {
                throw new AssertionError("performance chunks did not unload " + phase + "/" + cycle);
            }

            fixture.later(20, () -> confirmPerformanceUnload(phase, cycle, before32, before33, before35, attempt + 1));
            return;
        }

        fixture.check(true, "performance chunks unloaded " + phase + " " + cycle);
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long maxTick = Arrays.stream(Bukkit.getTickTimes()).max().orElse(0);
        fixture.plugin.getLogger().info("BLOCK METRIC " + phase + " unload_cycle=" + cycle + " heap_used=" + heap.getUsed()
            + " average_tick_ms=" + Bukkit.getAverageTickTime() + " max_sample_tick_ns=" + maxTick);
        long ordinaryMarks = chunkMarkCount(32);
        long denseMarks = chunkMarkCount(33);
        fixture.check(ordinaryMarks == 0 && denseMarks == benchmarkMarks,
            "saved marks after unload and reload " + phase + "/" + cycle);
        int ordinaryBytes = chunkPdcBytes(32);
        int denseBytes = chunkPdcBytes(33);
        int stableBytes = chunkPdcBytes(35);
        fixture.check(stableDenseMarks.equals(readChunkMarks(35)) && stableBytes == stableDenseBytes,
            "unchanged dense marks and PDC size survive reload " + phase + "/" + cycle);
        fixture.plugin.getLogger().info("BLOCK METRIC " + phase + " reload_cycle=" + cycle
            + " ordinary_pdc_bytes=" + ordinaryBytes + " dense_pdc_bytes=" + denseBytes
            + " stable_dense_pdc_bytes=" + stableBytes + " stable_dense_marks=" + stableDenseMarks.size()
            + " dense_marks=" + denseMarks + " before_unload_bytes="
            + benchmarkOrdinaryBytes + "/" + benchmarkDenseBytes);
        if (cycle < 2) {
            unloadPerformance(phase, cycle + 1);
            return;
        }

        fixture.finish(phase);
    }
}
