// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.Bukkit;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable, in-world Paper probe. It never runs against an existing server. */
public final class Probe extends JavaPlugin {
    @Override public void onEnable() {
        var fixture = new MovementFixture(this, Bukkit.getWorlds().getFirst());
        fixture.verifyDisposable();
        var effects = new EffectBoundaries(fixture);
        var pistons = new PistonScenarios(fixture);
        var recovery = new MovementRecovery(fixture, pistons::dismantle);
        var blasts = new BlastScenarios(fixture);
        var rewards = new TntRewards(fixture);
        var bed = new BedExplosion(fixture);
        for (Listener listener : java.util.List.of(fixture, effects, pistons, recovery, blasts, rewards, bed)) {
            Bukkit.getPluginManager().registerEvents(listener, this);
        }
        fixture.later(10, () -> {
            String phase;
            try {
                phase = Files.readString(Path.of("phase")).trim();
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Cannot read movement phase", failure);
            }
            boolean restart = phase.equals("restart");
            Runnable explosions = () -> blasts.start(restart, () -> rewards.start(restart, () -> {
                bed.run(restart);
                var partial = PartialTransfer.prepare(fixture);
                Runnable done = () -> {
                    fixture.complete(phase);
                    Bukkit.shutdown();
                };
                if (restart) partial.resume(done);
                else partial.interrupt(done);
            }));
            switch (phase) {
                case "first" -> pistons.start(effects::checkEffectBoundaries, explosions);
                case "crash" -> recovery.interruptMovement();
                case "restart" -> recovery.start(explosions);
                default -> throw new IllegalStateException("unknown phase " + phase);
            }
        });
    }
}
