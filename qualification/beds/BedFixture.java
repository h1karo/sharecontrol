// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

abstract class BedFixture {
    final JavaPlugin plugin;
    final Player player;
    final World world;

    BedFixture(JavaPlugin plugin, Player player, World world) {
        this.plugin = plugin;
        this.player = player;
        this.world = world;
    }

    final byte[] mark(Block block) {
        var key = BlockMarkFixture.key(block);
        return block.getChunk().getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
    }

    final void markSupport(Block block) {
        var key = BlockMarkFixture.key(block);
        block.getChunk().getPersistentDataContainer().set(key, PersistentDataType.BYTE_ARRAY,
            BlockMarkFixture.v1("stone", new UUID(15, 10)));
    }

    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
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
