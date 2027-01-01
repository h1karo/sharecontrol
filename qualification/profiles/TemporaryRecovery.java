// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.google.inject.Guice;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.paper.PaperModulesKt;
import ru.h1karo.sharecontrol.paper.config.runtime.ConfigurationLifecycle;
import ru.h1karo.sharecontrol.paper.config.runtime.ReloadConfiguration;
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileLifecycle;
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryItemRecovery;
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator;

/** Exercise a separate profile attachment without disabling the installed plugin or replacing the player. */
final class TemporaryRecovery {
    private static final NamespacedKey KEY = NamespacedKey.fromString("sharecontrol:profiles_death_items_survival");
    private final JavaPlugin plugin;
    private final Player player;
    private final Consumer<Runnable> later;
    private final Runnable finish;

    TemporaryRecovery(JavaPlugin plugin, Player player, Consumer<Runnable> later, Runnable finish) {
        this.plugin = plugin;
        this.player = player;
        this.later = later;
        this.finish = finish;
    }

    void verify() {
        var injector = Guice.createInjector(PaperModulesKt.paperModules(plugin));
        injector.getInstance(ConfigurationLifecycle.class).start();
        var profiles = injector.getInstance(ProfileLifecycle.class);
        var reload = injector.getInstance(ReloadConfiguration.class);
        var recovery = injector.getInstance(TemporaryItemRecovery.class);
        profiles.start();
        injector.getInstance(ProfileCoordinator.class).join(player);

        var data = player.getPersistentDataContainer();
        check(!data.has(KEY) && player.getInventory().isEmpty(), "empty Survival before recovery");
        var bytes = ItemStack.serializeItemsAsBytes(List.of(ItemStack.of(Material.EMERALD, 5)));
        data.set(KEY, PersistentDataType.BYTE_ARRAY, bytes);
        schedule(reload);
        profiles.stop();
        later.accept(() -> {
            unchanged(bytes, "after detach");
            var before = pending();
            recovery.schedule(player);
            check(pending().equals(before), "direct recovery ignored while detached");
            reload.reload();
            check(pending().equals(before), "reload ignored while detached");
            verifyReattachment(profiles, reload, bytes);
        });
    }

    private void verifyReattachment(ProfileLifecycle profiles, ReloadConfiguration reload, byte[] bytes) {
        profiles.start();
        schedule(reload);
        profiles.stop();
        profiles.start();
        later.accept(() -> {
            unchanged(bytes, "after reattachment");
            schedule(reload);
            later.accept(() -> {
                profiles.stop();
                var inventory = player.getInventory();
                check(!player.getPersistentDataContainer().has(KEY) &&
                    ItemStack.of(Material.EMERALD, 5).equals(inventory.getItem(0)), "current reload pays once");
                inventory.clear(0);
                check(inventory.isEmpty(), "no duplicate delivery");
                finish.run();
            });
        });
    }

    private void schedule(ReloadConfiguration reload) {
        var before = pending();
        reload.reload();
        var scheduled = pending();
        scheduled.removeAll(before);
        check(scheduled.size() == 1, "one task from the registered reload subscriber");
    }

    private Set<Integer> pending() {
        var ids = new HashSet<Integer>();
        for (var task : Bukkit.getScheduler().getPendingTasks()) {
            if (task.getOwner() == plugin) ids.add(task.getTaskId());
        }
        return ids;
    }

    private void unchanged(byte[] bytes, String phase) {
        check(plugin.isEnabled() && Bukkit.getPlayer(player.getUniqueId()) == player && !player.isDead(),
            "same live player " + phase);
        var saved = player.getPersistentDataContainer().get(KEY, PersistentDataType.BYTE_ARRAY);
        check(Arrays.equals(saved, bytes) && player.getInventory().isEmpty(), "obsolete recovery inert " + phase);
    }

    private void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        plugin.getLogger().info("PROFILE OK " + label);
    }
}
