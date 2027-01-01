// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class BedProbe extends JavaPlugin implements Listener {
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        BedFixture.later(this, 800, () -> { throw new AssertionError("bed scenario timeout"); });
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void join(PlayerJoinEvent event) {
        BedFixture.check(event.getPlayer().getName().equals("PlanEight"), "expected player");
        var player = event.getPlayer();
        switch (System.getProperty("bed.phase", "server")) {
            case "server" -> BedFixture.later(this, 5, () -> start(player));
            case "credit" -> {
                BedBatchRecovery.prepare(this, player, player.getWorld()).resume();
                registerSettlement(player, player.getWorld()).resume(true);
            }
            case "placed" -> registerSettlement(player, player.getWorld()).resume(false);
            default -> throw new AssertionError("unknown bed phase");
        }
    }

    private void start(Player player) {
        BedFixture.check(player.getGameMode() == GameMode.SURVIVAL, "Survival player");
        var world = player.getWorld();
        BedBatchRecovery.prepare(this, player, world).run();
        var offline = registerSettlement(player, world);
        var breaks = new BedBreaks(this, player, world, offline::scheduleRollback);
        var placement = new NativePlacement(this, player, world, breaks::start);
        Bukkit.getPluginManager().registerEvents(breaks, this);
        Bukkit.getPluginManager().registerEvents(placement, this);
        var synthetic = new SyntheticPlacement(this, player, world, placement::start);
        new BedPlacementVeto(this, player, synthetic::start).start();
    }

    private OfflineSettlement registerSettlement(Player player, World world) {
        var offline = new OfflineSettlement(this, player, world);
        Bukkit.getPluginManager().registerEvents(offline, this);
        return offline;
    }
}
