// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import com.google.inject.Guice;
import com.google.inject.Injector;
import java.util.List;
import org.bukkit.plugin.java.JavaPlugin;

/** Assemble the installed modules without publishing another command. */
final class BlockEnablement {
    @SuppressWarnings("unchecked")
    static Injector assemble(JavaPlugin plugin) throws Exception {
        var modules = plugin.getClass().getDeclaredMethod("pluginModules");
        modules.setAccessible(true);
        var injector = Guice.createInjector((List<com.google.inject.Module>) modules.invoke(plugin));
        injector.getInstance(ru.h1karo.sharecontrol.paper.command.PaperCommands.class);
        return injector;
    }
}
