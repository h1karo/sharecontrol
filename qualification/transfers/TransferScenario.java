// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.plugin.java.JavaPlugin;

abstract class TransferScenario implements Listener {
    final JavaPlugin plugin;
    final Player builder, observer;
    final World world;
    final Location location;
    final String phase;

    TransferScenario(JavaPlugin plugin, Player builder, Player observer, World world, Location location, String phase) {
        this.plugin = plugin;
        this.builder = builder;
        this.observer = observer;
        this.world = world;
        this.location = location;
        this.phase = phase;
    }

    abstract void start();

    final void check(boolean ok, String label) {
        check(phase, ok, label);
    }

    static void check(String phase, boolean ok, String label) {
        if (!ok) throw new AssertionError(phase + " " + label);
    }

    final void finish() {
        plugin.getLogger().info("TRANSFER PASS " + phase);
        Bukkit.shutdown();
    }

    final void later(int ticks, Runnable action) {
        later(plugin, ticks, action);
    }

    static void later(JavaPlugin plugin, int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try { action.run(); } catch (Throwable problem) {
                problem.printStackTrace();
                Bukkit.shutdown();
            }
        }, ticks);
    }
}
