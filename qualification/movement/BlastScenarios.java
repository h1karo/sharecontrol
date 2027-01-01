// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.HashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;

final class BlastScenarios implements Listener {
    private final MovementFixture fixture;

    BlastScenarios(MovementFixture fixture) {
        this.fixture = fixture;
    }

    private int blast = -1;
    private TNTPrimed blastTnt;
    private EntityExplodeEvent blastEvent;
    private boolean cancelBlast, addedLate;
    private boolean restarting;
    private final Map<Integer,Integer> blastsSeen = new HashMap<>();
    private final Map<Integer,Integer> mixedSeen = new HashMap<>();
    private final Map<Integer,Integer> blastSources = new HashMap<>();
    private Runnable next;

    void start(boolean restarting, Runnable next) {
        this.restarting = restarting;
        this.next = next;
        doBlast(0);
    }

    private void doBlast(int index) {
        if (index==6) {
            blast=-1;
            next.run(); return;
        }
        blast=index;
        addedLate=false;
        cancelBlast=(index % 2)==1;
        int x=200+index*24, y=240, z=200;
        Player player=Bukkit.getOnlinePlayers().iterator().next();
        boolean allowBypass=((index/2)%2==0) != restarting;
        fixture.setBypass(allowBypass);
        player.setFlying(true);
        player.teleport(new Location(fixture.world,x+8,y+1,z+0.5));
        fixture.check(player.hasPermission("sharecontrol.bypass.protected-break")==allowBypass,
            "nearby blast bypass=" + allowBypass + " " + index);
        for (int dx=-6;dx<=6;dx++) for (int dz=-6;dz<=6;dz++) fixture.load(x+dx,z+dz);
        Block protectedBlock=fixture.at(x-1,y,z), ordinary=fixture.at(x+1,y,z);
        protectedBlock.setType(Material.GLASS,false); fixture.mark(protectedBlock);
        ordinary.setType(Material.GLASS,false);
        Block extra=fixture.at(x,240,210);extra.setType(Material.STONE,false);fixture.mark(extra);
        Location center=new Location(fixture.world,x+0.5,y+0.5,z+0.5);
        switch (index / 2) {
            case 0 -> blastTnt = fixture.world.spawn(center, TNTPrimed.class, t -> {
                t.setGravity(false);
                t.setFuseTicks(1);
                t.setYield(4);
            });
            case 1 -> fixture.world.spawn(center,Creeper.class,c -> { c.setGravity(false); c.setAI(false); c.setExplosionRadius(4); }).explode();
            case 2 -> fixture.world.createExplosion(center,4,false,true);
        }

        Runnable verify = () -> {
            fixture.check(blastsSeen.getOrDefault(index,0)>0,"native blast source " + (index/2) + " cancel=" + cancelBlast);
            fixture.check(blastSources.getOrDefault(index,-1)==index/2,"correct native event type " + index);
            fixture.check(mixedSeen.getOrDefault(index,0)>0,"mixed blast candidates " + index);
            fixture.check(protectedBlock.getType()==Material.GLASS && fixture.marked(protectedBlock,"glass"),"blast preserves mark " + index);
            fixture.check(ordinary.getType()==(cancelBlast ? Material.GLASS : Material.AIR) && fixture.empty(ordinary),
                "ordinary blast outcome " + index);
            fixture.check(addedLate && extra.getType()==Material.STONE && fixture.marked(extra,"stone"),"late marked list addition preserved " + index);
            doBlast(index+1);
        };

        if (blastTnt == null) {
            fixture.later(6, verify);
        } else {
            fixture.later(1, () -> awaitBlast(1, verify));
        }
    }

    private void awaitBlast(int elapsed, Runnable verify) {
        if (blastEvent != null) {
            if (blastEvent.isCancelled() != cancelBlast) {
                throw new AssertionError("Unexpected final cancellation for " + blastTnt.getUniqueId());
            }

            blastTnt = null;
            blastEvent = null;
            verify.run();
            return;
        }

        if (elapsed >= 100) {
            throw new AssertionError("Missing LOWEST explosion after " + elapsed + " ticks, restart="
                + restarting + " index=" + blast + " id=" + blastTnt.getUniqueId()
                + " age=" + blastTnt.getTicksLived() + " fuse=" + blastTnt.getFuseTicks());
        }

        fixture.later(1, () -> awaitBlast(elapsed + 1, verify));
    }

    private void observeBlast(java.util.List<Block> blocks, int source) {
        if (blast<0) return;
        int x=200+blast*24;
        blastsSeen.merge(blast,1,Integer::sum);
        blastSources.put(blast,source);
        if (blocks.contains(fixture.at(x-1,240,200)) && blocks.contains(fixture.at(x+1,240,200))) {
            mixedSeen.merge(blast,1,Integer::sum);
        }
    }
    @EventHandler(priority=EventPriority.LOWEST) public void blastBlocks(BlockExplodeEvent e) {
        fixture.plugin.getLogger().info("BLOCK SOURCE " + (e.getExplodedBlockState()==null ? "none" : e.getExplodedBlockState().getType()));
        if (blastTnt == null) {
            observeBlast(e.blockList(),2);
        }
    }
    @EventHandler(priority=EventPriority.LOWEST) public void blastEntities(EntityExplodeEvent e) {
        if (blastTnt != null) {
            if (!blastTnt.getUniqueId().equals(e.getEntity().getUniqueId())) {
                return;
            }

            blastEvent = e;
        }

        int source=e.getEntity() instanceof TNTPrimed ? 0 : e.getEntity() instanceof Creeper ? 1 : -1;
        observeBlast(e.blockList(),source);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void cancelBlocks(BlockExplodeEvent e) {
        if (blast >= 0 && blastTnt == null) {
            addedLate=e.blockList().add(fixture.at(200+blast*24,240,210));
            if(cancelBlast) e.setCancelled(true);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void cancelEntities(EntityExplodeEvent e) {
        if (blast >= 0 && (blastTnt == null || blastEvent == e)) {
            addedLate=e.blockList().add(fixture.at(200+blast*24,240,210));
            if(cancelBlast) e.setCancelled(true);
        }
    }
}
