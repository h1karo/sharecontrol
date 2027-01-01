// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.HashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;

final class TntRewards implements Listener {
    private final MovementFixture fixture;

    TntRewards(MovementFixture fixture) {
        this.fixture = fixture;
    }

    private boolean restarting;
    private boolean rewardActive;
    private boolean rewardCancel;
    private TNTPrimed rewardTnt;
    private EntityExplodeEvent rewardEvent;
    private boolean rewardSeen;
    private int rewardX;
    private final Map<Material,Integer> rewardSpawns = new HashMap<>();
    private int rewardXp;
    private Runnable next;

    void start(boolean restarting, Runnable next) {
        this.restarting = restarting;
        this.next = next;
        doRewards(0);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void itemSpawn(ItemSpawnEvent e) {
        var item=e.getEntity().getItemStack();
        if (rewardActive) rewardSpawns.merge(item.getType(),item.getAmount(),Integer::sum);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void entitySpawn(EntitySpawnEvent e) {
        if (!(e.getEntity() instanceof ExperienceOrb orb)) return;
        if (rewardActive) rewardXp+=orb.getExperience();
    }

    @EventHandler(priority=EventPriority.LOWEST) public void blastEntities(EntityExplodeEvent e) {
        if (isRewardExplosion(e)) {
            rewardEvent = e;
            rewardSeen = e.blockList().contains(fixture.at(rewardX-1,240,300)) && e.blockList().contains(fixture.at(rewardX+1,240,300));
            fixture.plugin.getLogger().info("Reward LOWEST id=" + rewardTnt.getUniqueId() + " tick=" + Bukkit.getCurrentTick()
                + " both=" + rewardSeen);
        }
    }

    @EventHandler(priority=EventPriority.HIGHEST) public void cancelEntities(EntityExplodeEvent e) {
        if (isRewardExplosion(e)) {
            e.setYield(1.0f);
            if (rewardCancel) e.setCancelled(true);
        }
    }

    private boolean isRewardExplosion(EntityExplodeEvent event) {
        return rewardActive && rewardTnt != null && rewardTnt.getUniqueId().equals(event.getEntity().getUniqueId());
    }

    private void awaitReward(int elapsed, Runnable verify) {
        if (rewardEvent != null) {
            verify.run();
        } else if (elapsed < 100) {
            fixture.later(1, () -> awaitReward(elapsed + 1, verify));
        } else {
            throw new AssertionError("Missing LOWEST reward explosion after " + elapsed + " ticks, restart="
                + restarting + " cancel=" + rewardCancel + " id=" + rewardTnt.getUniqueId() + " age=" + rewardTnt.getTicksLived() + " fuse=" + rewardTnt.getFuseTicks());
        }
    }

    private void doRewards(int index) {
        if (index==2) {
            next.run(); return;
        }
        int x=400+index*32+(restarting ? 80 : 0), y=240, z=300;
        rewardX=x;
        for (int dx=-6;dx<=6;dx++) for (int dz=-6;dz<=6;dz++) fixture.load(x+dx,z+dz);
        Block protectedBlock=fixture.at(x-1,y,z), ordinary=fixture.at(x+1,y,z);
        protectedBlock.setType(Material.OAK_PLANKS,false); fixture.mark(protectedBlock);
        ordinary.setType(Material.DIRT,false);
        Location center=new Location(fixture.world,x+0.5,y+0.5,z+0.5);
        rewardActive=true; rewardCancel=index==1; rewardSeen=false;
        rewardSpawns.clear(); rewardXp=0;
        rewardEvent = null;
        rewardTnt = fixture.world.spawn(center,TNTPrimed.class,t -> { t.setGravity(false); t.setFuseTicks(1); t.setYield(4); });
        fixture.plugin.getLogger().info("Reward spawn id=" + rewardTnt.getUniqueId() + " tick=" + Bukkit.getCurrentTick());
        fixture.later(1, () -> awaitReward(1, () -> {
            rewardActive=false;
            fixture.check(rewardEvent.isCancelled() == rewardCancel, "TNT final cancellation=" + rewardCancel);
            fixture.check(rewardSeen,"TNT reward event includes both blocks cancel=" + rewardCancel);
            fixture.check(protectedBlock.getType()==Material.OAK_PLANKS && fixture.marked(protectedBlock,"oak_planks"),
                "TNT preserves marked oak cancel=" + rewardCancel);
            fixture.check(ordinary.getType()==(rewardCancel ? Material.DIRT : Material.AIR) && fixture.empty(ordinary),
                "TNT ordinary dirt state cancel=" + rewardCancel);
            int liveDirt=fixture.itemCount(center,6,Material.DIRT), liveOak=fixture.itemCount(center,6,Material.OAK_PLANKS);
            int liveXp=fixture.xpCount(center,6);
            fixture.check(rewardSpawns.getOrDefault(Material.DIRT,0)==(rewardCancel ? 0 : 1) &&
                rewardSpawns.getOrDefault(Material.OAK_PLANKS,0)==0 && rewardXp==0 &&
                liveDirt==(rewardCancel ? 0 : 1) && liveOak==0 && liveXp==0,
                "TNT dirt drops, no protected items or XP cancel=" + rewardCancel +
                " spawned=" + rewardSpawns + " xp=" + rewardXp + " live=" + liveDirt + "/" + liveOak + "/" + liveXp);
            doRewards(index+1);
        }));
    }
}
