// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.Arrays;
import java.util.HexFormat;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;

final class PistonScenario implements Listener {
    private final BlockFixture fixture;
    private int observedPistons;
    private Block watchedPiston;
    private Block watchedCrossPiston;
    private boolean crossCancelled;
    private Block lateBase;
    private BlockPistonExtendEvent changed;
    private boolean vetoObserved, journalObserved;

    private boolean hasJournal(Block base) {
        return base.getChunk().getPersistentDataContainer().getKeys().stream()
            .anyMatch(k -> k.toString().startsWith("sharecontrol:movement_"));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void attachAfterPlanning(BlockPistonExtendEvent event) {
        if (event.getBlock().equals(lateBase) && changed == null) {
            attachTorch(lateBase.getZ());
            changed = event;
        }
    }

    private void attachTorch(int z) {
        var torch = (Directional) Material.WALL_TORCH.createBlockData();
        torch.setFacing(BlockFace.SOUTH);
        fixture.block(81, z + 1).setBlockData(torch, false);
        fixture.check(torch.isSupported(fixture.block(81, z + 1)), "wall torch supported by marked source");
    }

    PistonScenario(BlockFixture fixture) {
        this.fixture = fixture;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void piston(BlockPistonExtendEvent event) {
        if (event == changed) {
            vetoObserved = event.isCancelled() && !hasJournal(event.getBlock());
        }

        if (event.getBlock().equals(watchedPiston) && !event.isCancelled()) {
            journalObserved |= hasJournal(event.getBlock());
            observedPistons++;
        }

        if (event.getBlock().equals(watchedCrossPiston)) {
            crossCancelled = event.isCancelled();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void retract(BlockPistonRetractEvent event) {
        if (event.getBlock().equals(watchedPiston)) {
            fixture.plugin.getLogger().info("BLOCK PISTON retract cancelled=" + event.isCancelled() + " blocks=" + event.getBlocks());
        }
    }

    void run(String phase, Runnable next) {
        int mixedZ = phase.equals("protect") ? 400 : 80;
        int vetoZ = mixedZ + 16;
        int crossZ = mixedZ + 36;
        fixture.forceArea(78, 100, mixedZ - 1, crossZ + 1);
        prepareMixedLanes(mixedZ, vetoZ);
        byte[] original = fixture.mark(fixture.block(81, mixedZ));
        byte[] vetoMark = fixture.mark(fixture.block(81, vetoZ));
        if (phase.equals("protect")) attachTorch(vetoZ);
        else lateBase = fixture.block(80, vetoZ);
        prepareCrossLane(crossZ);
        byte[] crossMark = fixture.mark(fixture.block(95, crossZ));
        watchedPiston = fixture.block(80, mixedZ);
        watchedCrossPiston = fixture.block(94, crossZ);
        powerLanes(mixedZ, vetoZ, crossZ, Material.REDSTONE_BLOCK);
        fixture.later(20, () -> {
            fixture.check(journalObserved, "MONITOR sees journal for admitted marked push");
            describeLane("push", 80, 84, mixedZ);
            describeLane("wall", 80, 84, vetoZ);
            describeLane("cross", 94, 97, crossZ);
            fixture.check(observedPistons > 0 && fixture.block(82, mixedZ).getType() == Material.STONE &&
                fixture.block(83, mixedZ).getType() == Material.GLASS && Arrays.equals(original, fixture.mark(fixture.block(82, mixedZ))) &&
                fixture.mark(fixture.block(81, mixedZ)) == null, "native mixed push moves mark and ordinary block");
            fixture.check(fixture.block(81, vetoZ).getType() == Material.STONE && Arrays.equals(vetoMark, fixture.mark(fixture.block(81, vetoZ))) &&
                fixture.block(81, vetoZ + 1).getType() == Material.WALL_TORCH,
                "direct wall torch veto preserves entire marked push");
            if (lateBase != null) {
                fixture.check(vetoObserved, "MONITOR sees changed event cancelled without a journal in its chunk");
                fixture.check(changed != null && changed.isCancelled() && fixture.block(82, vetoZ).getType() == Material.GLASS
                    && fixture.mark(fixture.block(82, vetoZ)) == null && fixture.block(83, vetoZ).isEmpty()
                    && !hasJournal(lateBase),
                    "HIGHEST attachment vetoes planned push without journal");
            }
            fixture.check(crossCancelled && fixture.block(95, crossZ).getType() == Material.STONE
                && Arrays.equals(crossMark, fixture.mark(fixture.block(95, crossZ)))
                && fixture.block(96, crossZ).getType().isAir() && fixture.mark(fixture.block(96, crossZ)) == null,
                "cross-chunk push veto preserves source and destination");
            powerLanes(mixedZ, vetoZ, crossZ, Material.STONE);
            fixture.later(20, () -> {
                describeLane("pull", 80, 84, mixedZ);
                fixture.check(fixture.block(81, mixedZ).getType() == Material.STONE && Arrays.equals(original, fixture.mark(fixture.block(81, mixedZ))) &&
                    fixture.block(82, mixedZ).getType().isAir() && fixture.mark(fixture.block(82, mixedZ)) == null &&
                    fixture.block(83, mixedZ).getType() == Material.GLASS && fixture.mark(fixture.block(83, mixedZ)) == null,
                    "native sticky pull returns mark");
                next.run();
            });
        });
    }

    private void prepareMixedLanes(int mixedZ, int vetoZ) {
        for (int z : new int[]{mixedZ, vetoZ}) {
            for (int x = 79; x <= 85; x++) {
                fixture.world.getBlockAt(x, 199, z).setType(Material.STONE, false);
                fixture.block(x, z).setType(Material.AIR, false);
            }

            var piston = (Directional) Material.STICKY_PISTON.createBlockData();
            piston.setFacing(BlockFace.EAST);
            fixture.block(80, z).setBlockData(piston, false);
            fixture.block(81, z).setType(Material.STONE, false);
            fixture.seed(fixture.block(81, z));
            fixture.block(82, z).setType(Material.GLASS, false);
        }
    }

    private void prepareCrossLane(int crossZ) {
        for (int x = 93; x <= 99; x++) {
            fixture.world.getBlockAt(x, 199, crossZ).setType(Material.STONE, false);
            fixture.block(x, crossZ).setType(Material.AIR, false);
        }

        var cross = (Directional) Material.STICKY_PISTON.createBlockData();
        cross.setFacing(BlockFace.EAST);
        fixture.block(94, crossZ).setBlockData(cross, false);
        fixture.block(95, crossZ).setType(Material.STONE, false);
        fixture.seed(fixture.block(95, crossZ));
    }

    private void powerLanes(int mixedZ, int vetoZ, int crossZ, Material powerSource) {
        fixture.world.getBlockAt(80, 199, mixedZ).setType(powerSource, true);
        fixture.world.getBlockAt(80, 199, vetoZ).setType(powerSource, true);
        fixture.world.getBlockAt(94, 199, crossZ).setType(powerSource, true);
    }

    private void describeLane(String label, int start, int end, int z) {
        for (int x = start; x <= end; x++) {
            Block target = fixture.block(x, z);
            byte[] data = fixture.mark(target);
            fixture.plugin.getLogger().info("BLOCK PISTON " + label + " " + x + "/" + z + " " + target.getType()
                + " mark=" + (data == null ? "none" : HexFormat.of().formatHex(data)));
        }
    }
}
