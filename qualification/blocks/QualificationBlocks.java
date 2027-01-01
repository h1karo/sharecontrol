// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable Paper qualification fixture. All server access uses public Paper APIs. */
public final class QualificationBlocks extends JavaPlugin {
    private World world;
    private BlockFixture fixture;

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        if (!world.setGameRule(GameRules.SPAWN_MOBS, false)
            || !Boolean.FALSE.equals(world.getGameRuleValue(GameRules.SPAWN_MOBS))) {
            throw new IllegalStateException("Could not disable mob spawning");
        }

        BlockFixture.later(this, 10, () -> awaitActors(0));
    }

    @Override public void onDisable() {
        if (fixture != null) {
            fixture.releaseForcedChunks();
        }
    }

    private void awaitActors(int attempts) {
        Player builder = Bukkit.getPlayerExact("PlanEight");
        Player miner = Bukkit.getPlayerExact("ObserverNine");
        if (builder == null || miner == null) {
            if (attempts >= 120) {
                throw new AssertionError("both test actors must join");
            }

            BlockFixture.later(this, 10, () -> awaitActors(attempts + 1));
            return;
        }

        String phase;
        try {
            phase = Files.readString(Path.of("phase")).trim();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        fixture = new BlockFixture(this, world, builder, miner);
        startPhase(phase);
    }

    private void startPhase(String phase) {
        var measurements = new BlockMeasurements(fixture);
        var pistons = new PistonScenario(fixture);
        var explosions = new ExplosionScenario(fixture, phase);
        Runnable complete = () -> {
            if (phase.equals("dismantle")) {
                measurements.seedPerformanceWorld();
            }

            fixture.later(10, () -> fixture.finish(phase));
        };
        var mining = new MiningScenario(fixture, () ->
            pistons.run(phase, () -> explosions.run(complete)));

        var manager = Bukkit.getPluginManager();
        manager.registerEvents(mining, this);
        manager.registerEvents(pistons, this);
        manager.registerEvents(explosions, this);
        manager.registerEvents(measurements, this);

        switch (phase) {
            case "protect" -> mining.preparePlacement();
            case "dismantle" -> mining.prepareMining(this::checkProbes);
            case "baseline", "performance" -> measurements.preparePerformance(phase);
            default -> throw new AssertionError("unknown phase " + phase);
        }
    }

    private void checkProbes(Block target) {
        var plugin = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
        if (plugin == null || !plugin.isEnabled()) throw new AssertionError("ShareControl inactive");
        try {
            var first = BlockEnablement.assemble(plugin);
            InspectProbe.checkCommands(plugin, first);
            InspectProbe.check(plugin, this, fixture.miner, fixture.builder.getUniqueId(), target);
            BlockStorageProbe.checkEditConflicts(plugin, first, target);
            BlockStorageProbe.check(plugin, first, target);
        } catch (Exception failure) {
            throw new AssertionError("command, inspection or storage probe failed", failure);
        }
    }
}
