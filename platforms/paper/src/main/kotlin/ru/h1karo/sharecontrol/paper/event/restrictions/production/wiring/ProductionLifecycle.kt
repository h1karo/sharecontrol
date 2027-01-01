// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.wiring

import com.google.inject.Inject
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.event.restrictions.production.MachineActions
import ru.h1karo.sharecontrol.paper.event.restrictions.production.entities.EntityActions
import ru.h1karo.sharecontrol.paper.event.restrictions.production.entities.LeashActions
import ru.h1karo.sharecontrol.paper.event.restrictions.production.items.ItemActions
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class ProductionLifecycle
    @Inject
    constructor(
        plugin: JavaPlugin,
        items: ItemActions,
        entities: EntityActions,
        leashes: LeashActions,
        machines: MachineActions,
    ) : LifecycleComponent {
        private val group = ListenerGroup(plugin)
        private val listeners = listOf(items, entities, leashes, machines)

        override fun start() = group.attach { listeners }

        override fun stop() = group.close()
    }
