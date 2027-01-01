// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.google.inject.Inject
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileItemGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileWorldGuard
import ru.h1karo.sharecontrol.paper.event.profiles.admission.AdmissionContinuations
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeRequests
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileModeListener
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryItemListener
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryItemRecovery
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class ProfileLifecycle
    @Inject
    @Suppress("LongParameterList")
    constructor(
        private val plugin: JavaPlugin,
        private val requests: ModeRequests,
        private val continuations: AdmissionContinuations,
        mode: ProfileModeListener,
        death: ProfileDeathListener,
        temporaryItems: TemporaryItemListener,
        private val recovery: TemporaryItemRecovery,
        items: ProfileItemGuard,
        world: ProfileWorldGuard,
        inventoryUses: ProfileInventoryUses,
    ) : LifecycleComponent {
        private val group = ListenerGroup(plugin, beforeDetach = ::detach, afterDetach = inventoryUses::clear)
        private val listeners = listOf(mode, death, temporaryItems, items, world, inventoryUses)

        override fun start() {
            continuations.attach()
            recovery.attach()
            group.attach { listeners }
        }

        private fun detach() {
            if (!plugin.isEnabled) {
                requests.cancelLoginsOnDisable()
            }

            continuations.detach()
            recovery.detach()
        }

        override fun stop() = group.close()
    }
