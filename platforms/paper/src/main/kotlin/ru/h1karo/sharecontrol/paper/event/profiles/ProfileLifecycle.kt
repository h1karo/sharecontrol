// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.google.inject.Inject
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileItemGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileWorldGuard
import ru.h1karo.sharecontrol.paper.event.profiles.admission.AdmissionContinuations
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileModeListener
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.ProfileTemporaryItems
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class ProfileLifecycle
    @Inject
    @Suppress("LongParameterList")
    constructor(
        plugin: JavaPlugin,
        private val continuations: AdmissionContinuations,
        mode: ProfileModeListener,
        death: ProfileDeathListener,
        temporaryItems: ProfileTemporaryItems,
        items: ProfileItemGuard,
        world: ProfileWorldGuard,
        inventoryUses: ProfileInventoryUses,
    ) : LifecycleComponent {
        private val group =
            ListenerGroup(plugin, beforeDetach = continuations::detach, afterDetach = inventoryUses::clear)
        private val listeners = listOf(mode, death, temporaryItems, items, world, inventoryUses)

        override fun start() {
            continuations.attach()
            group.attach { listeners }
        }

        override fun stop() = group.close()
    }
