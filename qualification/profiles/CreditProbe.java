// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package probe;

import java.nio.file.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class CreditProbe extends JavaPlugin {
    public void onEnable() {
        var stage = System.getProperty("probe.stage");
        Bukkit.getScheduler().runTask(this, () -> {
            try {
                check(Bukkit.getVersion().startsWith("26.3-" + System.getenv("PAPER_BUILD") + "-"), Bukkit.getVersion());
                var sc = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
                check(sc != null && sc.isEnabled(), "ShareControl enabled");
                var directory = Files.createDirectories(Bukkit.getServer().getLevelDirectory().resolve("players/data"));
                if (stage.equals("hold")) new RefundFaults(sc, getLogger()).run(Files.createDirectories(getDataFolder().toPath()));
                new RefundScenario(sc, getLogger()).run(directory, stage);
                new SpectatorRecovery(getLogger()).run(directory, stage, sc);
                check(Bukkit.getWorlds().stream().allMatch(w -> w.getEntitiesByClass(Item.class).isEmpty()), "no world items");
                getLogger().info("PROBE PASS "+stage);
            } catch (Throwable problem) {
                problem.printStackTrace();
            } finally {
                Bukkit.shutdown();
            }
        });
    }

    private void check(boolean ok,String label) {
        if (!ok) throw new AssertionError(label);
        getLogger().info("PROBE OK "+label);
    }
}
