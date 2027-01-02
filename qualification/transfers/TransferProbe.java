// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class TransferProbe extends JavaPlugin implements Listener {
    private Player builder, observer;

    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        TransferScenario.later(this, 1100, () -> { throw new AssertionError("scenario timeout"); });
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void join(PlayerJoinEvent event) {
        var p = event.getPlayer();
        switch (p.getName()) {
            case "PlanEight" -> builder = p;
            case "ObserverNine" -> observer = p;
            default -> throw new AssertionError("unexpected player");
        }
        if (builder != null && observer != null) TransferScenario.later(this, 5, this::start);
    }

    private void start() {
        var phase = System.getProperty("transfer.phase");
        var world = builder.getWorld();
        var location = new Location(world, 2.5, 91, 1.5);
        for (int x = -6; x <= 26; x++) for (int z = -2; z <= 15; z++) {
            world.getBlockAt(x, 90, z).setType(Material.STONE, false);
        }
        TransferScenario.check(phase, builder.teleport(location) && observer.teleport(location.clone().add(2, 0, 0)), "positions");
        TransferScenario.check(phase, observer.getGameMode() == GameMode.SURVIVAL, "observer Survival");
        builder.setGameMode(GameMode.CREATIVE);
        TransferScenario.later(this, 5, () -> {
            TransferScenario.check(phase, builder.getGameMode() == GameMode.CREATIVE, "builder Creative");
            TransferScenario scenario = switch (phase) {
                case "direct" -> new DirectItemUse(this, builder, observer, world, location, phase);
                case "pickup" -> new PendingPickup(this, builder, observer, world, location, phase);
                case "machines" -> new MachineProduction(this, builder, observer, world, location, phase);
                case "menus" -> new MenuAuthorization(this, builder, observer, world, location, phase);
                case "nestedclose", "nestedfail", "nestedcancel", "nested",
                     "death", "keepdeath", "keepcancel", "keepnested", "keepnestedfail" ->
                    new MenuLifecycle(this, builder, observer, world, location, phase);
                default -> throw new AssertionError(phase);
            };
            Bukkit.getPluginManager().registerEvents(scenario, this);
            scenario.start();
        });
    }
}
