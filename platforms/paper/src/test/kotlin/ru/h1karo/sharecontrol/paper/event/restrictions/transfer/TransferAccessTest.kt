// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferGrant
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferRequest.Decision
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import java.lang.reflect.Proxy
import java.util.UUID

internal class TransferAccessTest {
    private val ready = ProfileState(ProfileMode.CREATIVE, usableProfile = true, pendingOrQuarantined = false)
    private var state = ready
    private var world = world("origin")
    private val player = player()
    private val click =
        Transfer(source = Endpoint.PERSONAL, destination = Endpoint.CONTAINER, operation = Operation.CLICK)

    @Test
    fun aPermissionCallbackCannotCarryItsGrantIntoAnotherWorldOrProfile() {
        val travel =
            access { _, _ ->
                world = world("another")
                true
            }
        assertEquals(Decision.DENY, travel.decideAndReportFailure(player, click))

        val switching =
            access { _, _ ->
                state = ready.copy(pendingOrQuarantined = true)
                true
            }
        assertEquals(Decision.DENY, switching.decideAndReportFailure(player, click))
    }

    @Test
    fun blockedParticipantsPreventPermissionLookupAndARecoveredProfileChecksAgain() {
        val peer = player()
        val transfer = Transfer(source = Endpoint.PLAYER, destination = Endpoint.PERSONAL, operation = Operation.CLICK)
        val checked = mutableListOf<String>()
        val access =
            access { _, node ->
                checked += node
                true
            }
        state = ready.copy(usableProfile = false)
        assertEquals(Decision.DENY, access.decideAndReportFailure(peer, transfer, player))
        state = ready
        world = world("restricted")
        assertEquals(Decision.DENY, access.decideAndReportFailure(player, click))
        assertEquals(emptyList<String>(), checked)
        world = world("origin")
        assertEquals(Decision.ALLOW, access.decideAndReportFailure(player, click))
        assertEquals(listOf("sharecontrol.creative.container"), checked)
    }

    @Test
    fun bothCreativeParticipantsAuthorizeInOrderAndTheLastCallbackCanInvalidateTheFirst() {
        val peer = player()
        val transfer = Transfer(source = Endpoint.PLAYER, destination = Endpoint.PERSONAL, operation = Operation.CLICK)
        val checked = mutableListOf<UUID>()
        var changeProfile = false
        val access =
            access { sender, _ ->
                checked += (sender as Player).uniqueId
                if (changeProfile && sender === peer) {
                    state = ready.copy(pendingOrQuarantined = true)
                }

                true
            }

        assertEquals(Decision.ALLOW, access.decideAndReportFailure(player, transfer, peer))
        assertEquals(listOf(player.uniqueId, peer.uniqueId), checked)
        checked.clear()
        changeProfile = true
        assertEquals(Decision.DENY, access.decideAndReportFailure(player, transfer, peer))
        assertEquals(listOf(player.uniqueId, peer.uniqueId), checked)
    }

    @Test
    fun onlyTheViewingSpectatorCanOpenStorageWithoutAPlayableProfile() {
        state = ProfileState(ProfileMode.SPECTATOR, usableProfile = false, pendingOrQuarantined = false)
        val viewer = player(player.uniqueId, GameMode.SPECTATOR)
        val open = click.copy(operation = Operation.OPEN)
        val access = access { _, _ -> error("No Creative permission lookup expected") }

        assertEquals(Decision.ALLOW, access.decideAndReportFailure(viewer, open))
        assertEquals(Decision.DENY, access.decideAndReportFailure(viewer, click))
        assertEquals(Decision.DENY, access.decideAndReportFailure(player(), open, viewer))
        state = state.copy(pendingOrQuarantined = true)
        assertEquals(Decision.DENY, access.decideAndReportFailure(viewer, open))
    }

    @Test
    fun aReplacementSessionWithTheSameIdUsesItsOwnModeAndPermissions() {
        val replacement = player(player.uniqueId)
        val access = access { sender, _ -> sender === replacement }

        assertEquals(Decision.DENY, access.decideAndReportFailure(player, click))
        assertEquals(Decision.ALLOW, access.decideAndReportFailure(replacement, click))
        val mismatched = player(player.uniqueId, GameMode.SURVIVAL)
        assertEquals(Decision.DENY, access.decideAndReportFailure(mismatched, click))
    }

    private fun access(provider: PermissionProvider): TransferAccess {
        val settings =
            object : PluginSettings {
                override val current =
                    PluginConfigurationReader().read(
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
        val actions = TransferGrant.entries.map { it.permission }.associateBy { it.node }
        val permissions = PaperAccess(provider, actions::get)
        return TransferAccess(profiles, settings, permissions)
    }

    private fun player(
        id: UUID = UUID.randomUUID(),
        mode: GameMode = GameMode.CREATIVE,
    ): Player =
        proxy(Player::class.java) {
            when (it) {
                "getUniqueId" -> id
                "getGameMode" -> mode
                "getWorld" -> world
                "isOnline" -> true
                else -> error(it)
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
}
