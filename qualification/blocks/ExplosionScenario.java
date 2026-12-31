// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;

final class ExplosionScenario implements Listener {
    private final BlockFixture fixture;
    private final String phase;
    private Block watchedBlastA;
    private Block watchedBlastB;
    private boolean mixedBlast;
    private boolean cancelBlast;
    private int blastSource;
    private TNTPrimed tnt;
    private EntityExplodeEvent observed;
    private Runnable complete;

    ExplosionScenario(BlockFixture fixture, String phase) {
        this.fixture = fixture;
        this.phase = phase;
    }

    void run(Runnable complete) {
        this.complete = complete;
        blastTest(0);
    }

    private boolean matches(EntityExplodeEvent event) {
        return tnt != null && tnt.getUniqueId().equals(event.getEntity().getUniqueId());
    }

    private void prime(Location center) {
        observed = null;
        tnt = fixture.world.spawn(center, TNTPrimed.class, entity -> {
            entity.setGravity(false);
            entity.setFuseTicks(1);
            entity.setYield(4);
        });
    }

    private void awaitBlast(int elapsed, Runnable verify) {
        if (observed != null) {
            if (observed.isCancelled() != cancelBlast) {
                throw new AssertionError("Unexpected TNT cancellation in " + phase + " id=" + tnt.getUniqueId());
            }

            tnt = null;
            observed = null;
            verify.run();
            return;
        }

        if (elapsed >= 100) {
            throw new AssertionError("No LOWEST TNT event in " + phase + " after " + elapsed
                + " ticks, id=" + tnt.getUniqueId() + " age=" + tnt.getTicksLived()
                + " fuse=" + tnt.getFuseTicks() + " cancel=" + cancelBlast);
        }

        fixture.later(1, () -> awaitBlast(elapsed + 1, verify));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void explosion(EntityExplodeEvent event) {
        if (matches(event)) {
            observed = event;
            observeBlast(event.blockList(), 0);
            event.setYield(1);
        } else if (tnt == null && event.getEntity() instanceof Creeper) {
            observeBlast(event.blockList(), 1);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void blockExplosion(BlockExplodeEvent event) {
        if (tnt == null) {
            observeBlast(event.blockList(), 2);
        }
    }

    private void observeBlast(List<Block> blocks, int source) {
        if (watchedBlastA != null && blocks.contains(watchedBlastA) && blocks.contains(watchedBlastB)) {
            mixedBlast = true;
            blastSource = source;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void cancelEntityExplosion(EntityExplodeEvent event) {
        if (cancelBlast && matches(event) && watchedBlastB != null && event.blockList().contains(watchedBlastB)) {
            event.setCancelled(true);
        }
    }

    private void blastTest(int index) {
        if (index == 4) {
            rewardBlast();
            return;
        }

        int x = 160 + index * 32;
        int z = phase.equals("protect") ? 448 : 160;
        fixture.forceArea(x-5, x+5, z-5, z+5);
        Block protectedBlock = fixture.block(x-1, z);
        Block ordinary = fixture.block(x+1, z);
        protectedBlock.setType(Material.GLASS, false);
        fixture.seed(protectedBlock);
        ordinary.setType(Material.GLASS, false);
        watchedBlastA = protectedBlock;
        watchedBlastB = ordinary;
        mixedBlast = false;
        cancelBlast = index == 3;
        blastSource = -1;
        Location center = new Location(fixture.world, x+.5, 200.5, z+.5);
        switch (index) {
            case 0, 3 -> prime(center);
            case 1 -> fixture.world.spawn(center, Creeper.class, c -> {
                c.setGravity(false);
                c.setAI(false);
                c.setExplosionRadius(4);
            }).explode();
            case 2 -> fixture.world.createExplosion(center, 4, false, true);
            default -> throw new AssertionError();
        }

        Runnable verify = () -> {
            fixture.check(mixedBlast && blastSource == (index == 3 ? 0 : index),
                "native mixed explosion observed " + index);
            fixture.check(protectedBlock.getType() == Material.GLASS && fixture.builderId(protectedBlock) != null,
                "explosion retains marked glass " + index);
            fixture.check(ordinary.getType() == (cancelBlast ? Material.GLASS : Material.AIR) && fixture.mark(ordinary) == null,
                "explosion removes ordinary glass " + index);
            cancelBlast = false;
            watchedBlastA = null;
            watchedBlastB = null;
            blastTest(index + 1);
        };

        if (tnt == null) {
            fixture.later(10, verify);
        } else {
            fixture.later(1, () -> awaitBlast(1, verify));
        }
    }

    private void rewardBlast() {
        int z = phase.equals("protect") ? 448 : 160;
        fixture.forceArea(250, 262, z-6, z+6);
        Block protectedBlock = fixture.block(255, z);
        Block ordinary = fixture.block(257, z);
        protectedBlock.setType(Material.OAK_PLANKS, false);
        fixture.seed(protectedBlock);
        ordinary.setType(Material.DIRT, false);
        watchedBlastA = protectedBlock;
        watchedBlastB = ordinary;
        mixedBlast = false;
        Location center = new Location(fixture.world, 256.5, 200.5, z+.5);
        prime(center);
        fixture.later(1, () -> awaitBlast(1, () -> {
            fixture.check(mixedBlast && protectedBlock.getType() == Material.OAK_PLANKS
                && fixture.builderId(protectedBlock) != null && ordinary.getType().isAir() && fixture.mark(ordinary) == null,
                "TNT reward control preserves marked block and removes ordinary");
            fixture.check(fixture.itemCount(ordinary, Material.DIRT) == 1 && fixture.itemCount(ordinary, Material.OAK_PLANKS) == 0
                && fixture.xpCount(ordinary) == 0, "TNT yields ordinary dirt and no marked rewards");
            watchedBlastA = null;
            watchedBlastB = null;
            complete.run();
        }));
    }
}
