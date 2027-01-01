// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.Arrays;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;

final class BedExplosion implements Listener {
    private final MovementFixture fixture;

    BedExplosion(MovementFixture fixture) {
        this.fixture = fixture;
    }

    private boolean bedBlastActive, bedBlastSeen, bedBlastCancelled;
    private int bedBlastX;

    @EventHandler(priority=EventPriority.LOWEST) public void blastBlocks(BlockExplodeEvent e) {
        if (bedBlastActive && e.blockList().contains(fixture.at(bedBlastX,240,320)) &&
            e.blockList().contains(fixture.at(bedBlastX+2,240,320))) bedBlastSeen=true;
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void cancelBlocks(BlockExplodeEvent e) {
        if (bedBlastActive) e.blockList().remove(fixture.at(bedBlastX,240,321));
    }
    @EventHandler(priority=EventPriority.MONITOR) public void finishBedBlast(BlockExplodeEvent e) {
        if (bedBlastActive) bedBlastCancelled=e.isCancelled() && !e.blockList().contains(fixture.at(bedBlastX,240,321));
    }

    void run(boolean restarting) {
        int x=520+(restarting ? 32 : 0);
        for (int dx=-6;dx<=6;dx++) for (int dz=-6;dz<=6;dz++) fixture.load(x+dx,320+dz);
        fixture.bedPair(x,240,320);
        Block foot=fixture.at(x,240,320), head=fixture.at(x,240,321), ordinary=fixture.at(x+2,240,320);
        ordinary.setType(Material.DIRT,false);
        byte[] original=fixture.bytes(foot), unknown=fixture.bytes(head); unknown[7]=30; fixture.put(head,unknown);
        String footData=foot.getBlockData().getAsString(), headData=head.getBlockData().getAsString();
        bedBlastX=x; bedBlastActive=true; bedBlastSeen=false; bedBlastCancelled=false;
        fixture.world.createExplosion(new Location(fixture.world,x+1.5,240.5,320.5),4,false,true);
        bedBlastActive=false;
        fixture.check(bedBlastSeen && bedBlastCancelled && ordinary.getType()==Material.DIRT &&
            foot.getBlockData().getAsString().equals(footData) && head.getBlockData().getAsString().equals(headData) &&
            Arrays.equals(fixture.bytes(foot),original) && Arrays.equals(fixture.bytes(head),unknown),
            "unreadable bed counterpart outside explosion list cancels whole blast");
    }
}
