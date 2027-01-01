// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.util.Modules;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.blocks.BlockPosition;
import ru.h1karo.sharecontrol.paper.PaperModulesKt;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup;
import ru.h1karo.sharecontrol.paper.command.PaperCommands;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundListener;
import ru.h1karo.sharecontrol.paper.blocks.changes.BlockChangeListener;
import ru.h1karo.sharecontrol.paper.blocks.mining.BedMarkCleanup;
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal;
import ru.h1karo.sharecontrol.paper.blocks.placement.BlockPlacementListener;
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemChecks;
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PaperPlacementItemChecks;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses;
import ru.h1karo.sharecontrol.paper.event.restrictions.production.items.ItemActions;
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup;

/** Assemble the installed modules without publishing another command. */
final class BlockEnablement {
    static Injector assemble(JavaPlugin plugin) {
        var injector = Guice.createInjector(PaperModulesKt.paperModules(plugin));
        injector.getInstance(PaperCommands.class);
        return injector;
    }

    static void checkOrder(JavaPlugin plugin) {
        var ticks = ServerTickEndEvent.getHandlerList();
        var cleanup = index(plugin, ticks, BedMarkCleanup.class, EventPriority.NORMAL);
        var changes = index(plugin, ticks, BlockChangeListener.class, EventPriority.NORMAL);
        var refunds = index(plugin, ticks, BedRefundListener.class, EventPriority.NORMAL);
        if (!(index(plugin, ticks, ProfileInventoryUses.class, EventPriority.LOWEST) < cleanup
            && cleanup < changes && changes < refunds
            && refunds < index(plugin, ticks, MovementJournal.class, EventPriority.MONITOR))) {
            throw new AssertionError("tick settlement and retry order");
        }
        var interactions = PlayerInteractEvent.getHandlerList();
        if (index(plugin, interactions, BlockPlacementListener.class, EventPriority.MONITOR) >=
            index(plugin, interactions, ItemActions.class, EventPriority.MONITOR)) {
            throw new AssertionError("placement reservation before production");
        }
        plugin.getLogger().info("BLOCK PASS installed tick order and placement before production at MONITOR");
    }

    private static int index(JavaPlugin plugin, HandlerList list, Class<?> type, EventPriority priority) {
        var handlers = Arrays.asList(list.getRegisteredListeners());
        var matches = handlers.stream().filter(r -> r.getPlugin() == plugin && type.isInstance(r.getListener())).toList();
        if (matches.size() != 1 || matches.getFirst().getPriority() != priority) {
            throw new AssertionError(type + " expected one " + priority + " registration, got " + matches);
        }
        return handlers.indexOf(matches.getFirst());
    }

    static void checkStackAdapter(JavaPlugin plugin, PlacementItemChecks checks) throws ReflectiveOperationException {
        var stack = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
        var unwrap = stack.getMethod("unwrap", ItemStack.class);
        var item = unwrap.getReturnType().getMethod("getItem");
        var block = Class.forName("net.minecraft.world.item.BlockItem");
        for (var material : List.of(Material.WHITE_BED, Material.DIAMOND)) {
            var input = ItemStack.of(material);
            var value = item.invoke(unwrap.invoke(null, input));
            boolean expected = material == Material.WHITE_BED;
            if (block.isInstance(value) != expected || checks.isBlockItem(input) != expected) {
                throw new AssertionError("native placement classification " + material);
            }
            plugin.getLogger().info("PROBE OK CraftItemStack.unwrap / getItem / BlockItem " + material);
        }
    }

    static Injector failResolutionOnce(JavaPlugin plugin, RuntimeException fault, int[] resolutions) {
        var paper = ListenerGroup.Companion.registration(plugin);
        return Guice.createInjector(Modules.override(PaperModulesKt.paperModules(plugin)).with(binder -> {
            binder.bind(PlacementItemChecks.Resolver.class).toInstance(() -> {
                if (++resolutions[0] == 1) throw fault;
                return PaperPlacementItemChecks.Companion.resolve();
            });
            binder.bind(ListenerGroup.Registration.class).toInstance(listener -> {
                if (resolutions[0] < 2) throw new AssertionError("registered before resolution");
                paper.register(listener);
            });
        }));
    }

    static Injector failAfterRegistration(JavaPlugin plugin, BlockPosition guarded, RuntimeException fault) {
        var paper = ListenerGroup.Companion.registration(plugin);
        var modules = Modules.override(PaperModulesKt.paperModules(plugin)).with(binder -> {
            var pending = binder.getProvider(PendingBlockLookup.class);
            int[] count = {0};
            binder.bind(ListenerGroup.Registration.class).toInstance(listener -> {
                if (!pending.get().contains(guarded)) throw new AssertionError("scan before first registration");
                paper.register(listener);
                var handlers = HandlerList.getRegisteredListeners(plugin);
                if (handlers.stream().noneMatch(r -> r.getListener() == listener)) {
                    throw new AssertionError("missing Paper registration before fault");
                }
                if (++count[0] == 3) throw fault;
            });
        });
        return Guice.createInjector(modules);
    }
}
