// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.restrictions.transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferDecision
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferGrant
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.paper.access.PermissionRegistrar
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
import java.lang.reflect.Proxy
import java.util.UUID

internal class TransferAccessTest {
    private val ready = ProfileState(ProfileMode.CREATIVE, usableProfile = true, pendingOrQuarantined = false)
    private var state = ready
    private var world = world("origin")
    private val player = player()
    private val click = Transfer(Endpoint.PERSONAL, Endpoint.CONTAINER, Operation.CLICK)

    @Test
    fun aPermissionCallbackCannotCarryItsGrantIntoAnotherWorldOrProfile() {
        val travel =
            access { _, _ ->
                world = world("another")
                true
            }
        assertEquals(TransferDecision.DENY, travel.decide(player, click))

        val switching =
            access { _, _ ->
                state = ready.copy(pendingOrQuarantined = true)
                true
            }
        assertEquals(TransferDecision.DENY, switching.decide(player, click))
    }

    @Test
    fun blockedParticipantsPreventPermissionLookupAndARecoveredProfileChecksAgain() {
        val peer = player()
        val transfer = Transfer(Endpoint.PLAYER, Endpoint.PERSONAL, Operation.CLICK)
        val checked = mutableListOf<String>()
        val access =
            access { _, node ->
                checked += node
                true
            }
        state = ready.copy(usableProfile = false)
        assertEquals(TransferDecision.DENY, access.decide(peer, transfer, player))
        state = ready
        world = world("restricted")
        assertEquals(TransferDecision.DENY, access.decide(player, click))
        assertEquals(emptyList<String>(), checked)
        world = world("origin")
        assertEquals(TransferDecision.ALLOW, access.decide(player, click))
        assertEquals(listOf("sharecontrol.creative.container"), checked)
    }

    private fun access(provider: PermissionProvider): TransferAccess {
        val settings =
            object : PluginSettings {
                override val current =
                    WorldPolicyConfigReader().read(
                        """
                        config-version: 1
                        defaults:
                          creative-admission: true
                        worlds:
                          restricted:
                            creative-admission: false
                        """.trimIndent(),
                    )
            }
        val profiles = ProfileAccess { if (it == player.uniqueId) state else ready }
        val permissions = PaperAccess(provider, LocalPermissions())
        TransferGrant.entries.forEach { permissions.register(it.permission) }
        return TransferAccess(profiles, settings, permissions)
    }

    private fun player(): Player {
        val id = UUID.randomUUID()
        return proxy(Player::class.java) {
            when (it) {
                "getUniqueId" -> id
                "getGameMode" -> GameMode.CREATIVE
                "getWorld" -> world
                "isOnline" -> true
                else -> error(it)
            }
        }
    }

    private fun world(name: String): World =
        proxy(World::class.java) {
            check(it == "getName")
            name
        }

    private fun <T> proxy(
        type: Class<T>,
        read: (String) -> Any,
    ): T =
        type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(instance)
                    "equals" -> instance === args?.firstOrNull()
                    else -> read(method.name)
                }
            },
        )

    private class LocalPermissions : PermissionRegistrar {
        override fun register(action: ActionPermission) = Unit

        override fun unregister(permissionNode: String) = Unit
    }
}
