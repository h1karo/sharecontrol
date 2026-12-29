// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import com.google.inject.Inject
import com.google.inject.Singleton
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.paper.lifecycle.Cleanup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

@Singleton
internal class PermissionLifecycle
    @Inject
    constructor(
        private val registrar: PermissionRegistrar,
        actions: Set<@JvmSuppressWildcards ActionPermission>,
    ) : LifecycleComponent {
        private val contributions = actions.toList()
        private val active = linkedMapOf<String, Registration>()

        fun findAction(node: String): ActionPermission? = active[node]?.action

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                for (action in contributions) {
                    require(action.node !in active) { "Permission action '${action.node}' is already registered" }
                    active[action.node] = Registration(action, registrar.register(action))
                }
            } catch (failure: Throwable) {
                release(Cleanup(failure))
            }
        }

        override fun stop() = release(Cleanup())

        private fun release(cleanup: Cleanup) {
            for (registration in active.values.toList().asReversed()) {
                cleanup.attempt { registration.handle.close() }
            }

            active.clear()
            cleanup.finish()
        }

        private class Registration(
            val action: ActionPermission,
            val handle: AutoCloseable,
        )
    }
