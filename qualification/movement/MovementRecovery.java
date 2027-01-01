// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import qualification.BlockMarkFixture;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Piston;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPistonExtendEvent;

final class MovementRecovery implements Listener {
    private final MovementFixture fixture;
    private final java.util.function.BiConsumer<Player, Runnable> dismantle;

    MovementRecovery(MovementFixture fixture, java.util.function.BiConsumer<Player, Runnable> dismantle) {
        this.fixture = fixture;
        this.dismantle = dismantle;
    }

    private Runnable explosions;

    void start(Runnable explosions) {
        this.explosions = explosions;
        fixture.load(132,139);
        fixture.power(132,139,false);
        restart();
    }

    private void recoveredConsumers() {
        Player player = Bukkit.getOnlinePlayers().iterator().next();
        var permission = player.addAttachment(fixture.plugin);
        permission.setPermission("sharecontrol.command.mark", true);
        permission.setPermission("sharecontrol.command.unmark", true);
        Block control = fixture.lane(182, 249);
        fixture.check(control.getType().isAir() && fixture.empty(control), "free control starts empty");
        control.setType(Material.GLASS, false);
        try {
            for (Block target : new Block[]{control, fixture.lane(183, 252)}) {
                boolean pending = target != control;
                Block source = target.getRelative(BlockFace.UP);
                fixture.check(source.getType().isAir() && target.getType() == Material.GLASS && fixture.empty(target),
                    "machine and command inputs");
                var data = (Directional)Material.DISPENSER.createBlockData();
                data.setFacing(BlockFace.DOWN);
                source.setBlockData(data, false);
                try {
                    var event = new io.papermc.paper.event.block.BlockPreDispenseEvent(
                        source, new org.bukkit.inventory.ItemStack(Material.STONE), 0);
                    Bukkit.getPluginManager().callEvent(event);
                    fixture.check(event.isCancelled() == pending, "registered machine veto pending=" + pending);
                } finally {
                    source.setType(Material.AIR, false);
                }

                player.teleport(target.getLocation().add(0.5, 2, 0.5).setDirection(new org.bukkit.util.Vector(0, -1, 0)));
                fixture.check(target.equals(player.getTargetBlockExact(5)) && player.performCommand("sc mark"),
                    "registered mark target pending=" + pending);
                fixture.check(fixture.empty(target) == pending, "registered mark result pending=" + pending);
                if (pending) {
                    var revision = fixture.revisedRecord("glass", 87, 136);
                    fixture.put(target, revision);
                    fixture.check(player.performCommand("sc unmark") &&
                        java.util.Arrays.equals(revision, fixture.bytes(target)), "journal guards newer revision");
                    target.getChunk().getPersistentDataContainer().remove(BlockMarkFixture.key(target));
                } else {
                    fixture.check(player.performCommand("sc unmark") && fixture.empty(target), "clear control mark");
                }
            }
        } finally {
            control.setType(Material.AIR, false);
            player.removeAttachment(permission);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void interruptDestination(BlockPistonExtendEvent e) {
        if (e.getBlock().getX()==180 && e.getBlock().getZ()==252 && !e.isCancelled()) {
            fixture.later(1,() -> fixture.lane(182,252).setType(Material.OBSIDIAN,false));
        }
    }

    void interruptMovement() {
        fixture.piston(180,252,true);
        fixture.chain(180,252);
        fixture.power(180,252,true);
        fixture.later(15,() -> {
            fixture.check(fixture.journalCount(180,252)==1 && fixture.lane(182,252).getType()==Material.OBSIDIAN &&
                fixture.marked(fixture.lane(181,252),"stone"),"new interrupted movement before abrupt stop");
            fixture.check(Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"minecraft:save-all flush"),"flush accepted");
            fixture.complete("crash");
            fixture.later(10,() -> {
                fixture.verifyDisposable();
                Runtime.getRuntime().halt(73);
            });
        });
    }

    private void restart() {
        if (Bukkit.getOnlinePlayers().isEmpty()) { fixture.later(10,this::restart); return; }
        fixture.load(180,252);
        fixture.check(fixture.journalCount(180,252)==1 && fixture.lane(182,252).getType()==Material.OBSIDIAN &&
            fixture.marked(fixture.lane(181,252),"stone"),"abrupt stop preserves partial world, mark and journal");
        recoveredConsumers();
        fixture.check(fixture.journalCount(180,252)==1, "moderation leaves the interrupted intent intact");
        fixture.lane(182,252).setType(Material.STONE,false);
        Player player=fixture.nearby(141);
        fixture.check(player.hasPermission("sharecontrol.bypass.protected-break"),"dismantle nearby bypass granted");
        fixture.load(132,139); fixture.load(132,140);
        fixture.later(8, () -> repairSavedMovements(player));
    }

    private void repairSavedMovements(Player player) {
        fixture.check(fixture.journalCount(139)==2,"both incomplete journals survive saved restart");
        fixture.check(fixture.lane(133,130).getType()==Material.STONE && fixture.marked(fixture.lane(133,130),"stone") &&
            fixture.empty(fixture.lane(134,130)),"successful mark survives saved restart");
        fixture.check(fixture.lane(132,139).getBlockData() instanceof Piston p && p.isExtended() &&
            fixture.lane(133,139).getType()==Material.PISTON_HEAD && fixture.lane(134,139).getType()==Material.OBSIDIAN,
            "power loss after reload cannot retract unresolved actuator");
        fixture.power(132,139,true);
        fixture.lane(134,139).setType(Material.STONE,false);
        fixture.put(fixture.lane(133,140),fixture.record("stone"));
        fixture.later(30, () -> verifyRepairs(player));
    }

    private void verifyRepairs(Player player) {
        fixture.check(fixture.journalCount(180,252)==0 && fixture.marked(fixture.lane(182,252),"stone") && fixture.empty(fixture.lane(181,252)),
            "repair after abrupt stop settles once");
        fixture.check(fixture.lane(134,139).getType()==Material.STONE && fixture.marked(fixture.lane(134,139),"stone") &&
            fixture.empty(fixture.lane(133,139)) && !fixture.journal(139),"destination repair completes journal");
        fixture.check(fixture.lane(134,140).getType()==Material.STONE && fixture.marked(fixture.lane(134,140),"stone") &&
            fixture.empty(fixture.lane(133,140)) && !fixture.journal(140),"record repair completes journal");
        dismantle.accept(player, explosions);
    }
}
