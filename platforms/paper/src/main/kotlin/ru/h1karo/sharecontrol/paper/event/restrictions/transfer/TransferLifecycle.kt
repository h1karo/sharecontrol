// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import com.google.inject.Inject
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class TransferLifecycle
    @Inject
    constructor(
        plugin: JavaPlugin,
        menus: MenuListener,
        items: ItemListener,
        activeMenus: ActiveMenus,
    ) : LifecycleComponent {
        private val group = ListenerGroup(plugin, afterDetach = activeMenus::clear)
        private val listeners = listOf(menus, items)

        override fun start() = group.attach { listeners }

        override fun stop() = group.close()
    }
