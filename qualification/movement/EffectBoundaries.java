// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExplodeEvent;

final class EffectBoundaries implements Listener {
    private final MovementFixture fixture;

    EffectBoundaries(MovementFixture fixture) {
        this.fixture = fixture;
    }

    private Block growthAddition;

    @EventHandler(priority = EventPriority.HIGHEST)
    public void addGrowthTarget(org.bukkit.event.world.StructureGrowEvent event) {
        if (growthAddition != null) event.getBlocks().add(growthAddition.getState());
    }

    void checkEffectBoundaries(Player player) {
        fixture.load(708, 120);
        Block ordinary = fixture.lane(708, 120), protectedBlock = fixture.lane(709, 120);
        ordinary.setType(Material.DIRT, false);
        protectedBlock.setType(Material.STONE, false);
        fixture.mark(protectedBlock);
        for (boolean late : new boolean[]{false, true}) {
            var targets = new java.util.ArrayList<>(java.util.List.of(ordinary.getState()));
            var growth = new org.bukkit.event.world.StructureGrowEvent(
                ordinary.getLocation(), org.bukkit.TreeType.TREE, false, null, targets);
            growthAddition = late ? protectedBlock : null;
            Bukkit.getPluginManager().callEvent(growth);
            growthAddition = null;
            fixture.check(growth.isCancelled() == late && growth.getBlocks().size() == (late ? 2 : 1)
                && fixture.marked(protectedBlock, "stone") && fixture.empty(ordinary), "growth final list late=" + late);
        }

        Creeper creeper = fixture.world.spawn(ordinary.getLocation(), Creeper.class, c -> c.setAI(false));
        try {
            for (int y : new int[]{fixture.world.getMinHeight() - 1, fixture.world.getMaxHeight()}) {
                Block outside = fixture.at(ordinary.getX(), y, ordinary.getZ());
                for (var source : java.util.List.<org.bukkit.entity.Entity>of(player, creeper)) {
                    var blocks = new java.util.ArrayList<>(java.util.List.of(ordinary, outside));
                    var event = new EntityExplodeEvent(source, ordinary.getLocation(), blocks, 1.0f,
                        org.bukkit.ExplosionResult.DESTROY);
                    Bukkit.getPluginManager().callEvent(event);
                    fixture.check(event.isCancelled() == (source == creeper) && blocks.size() == 2,
                        "height y=" + y + " selective=" + (source == creeper));
                }
            }
        } finally {
            creeper.remove();
        }
    }
}
