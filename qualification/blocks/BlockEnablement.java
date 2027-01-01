// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.util.Modules;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition;
import ru.h1karo.sharecontrol.paper.PaperModulesKt;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup;
import ru.h1karo.sharecontrol.paper.command.PaperCommands;
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup;

/** Assemble the installed modules without publishing another command. */
final class BlockEnablement {
    static Injector assemble(JavaPlugin plugin) {
        var injector = Guice.createInjector(PaperModulesKt.paperModules(plugin));
        injector.getInstance(PaperCommands.class);
        return injector;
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
