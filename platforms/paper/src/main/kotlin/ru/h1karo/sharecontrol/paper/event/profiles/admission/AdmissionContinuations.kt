// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileSession
import java.util.UUID

/** Tick delivery belongs to one listener attachment and one login, even when Paper reuses the player. */
internal class AdmissionContinuations(
    private val profiles: ProfileCoordinator,
    private val nextTick: (() -> Unit) -> Unit,
    private val registered: (UUID) -> Player?,
    private val enabled: () -> Boolean,
    private val scheduleRecovery: (Player) -> Unit,
) {
    private var attachment: Any? = null

    fun attach() {
        attachment = Any()
    }

    fun detach() {
        attachment = null
    }

    fun finishNextTick(
        player: Player,
        completion: ModeRequests.Completion.NextTick,
        checkWorld: () -> Unit,
    ) {
        val token = attachment ?: return
        val membership = completion.attempt.membership
        nextTick {
            if (current(token, player, membership)) {
                profiles.finish(player, completion.attempt)

                // Respawn may have finished the attempt. Its world check still belongs to this login.
                if (completion.recheckWorld && current(token, player, membership)) {
                    checkWorld()
                }

                recoverIfCurrent(token, player, membership)
            }
        }
    }

    fun retryWorldNextTick(
        player: Player,
        checkWorld: () -> Unit,
    ) {
        val token = attachment ?: return
        val membership = profiles.findMembership(player) ?: return
        nextTick {
            if (current(token, player, membership)) {
                checkWorld()
                recoverIfCurrent(token, player, membership)
            }
        }
    }

    private fun recoverIfCurrent(
        token: Any,
        player: Player,
        membership: ProfileSession.Membership,
    ) {
        if (current(token, player, membership)) {
            scheduleRecovery(player)
        }
    }

    private fun current(
        token: Any,
        player: Player,
        membership: ProfileSession.Membership,
    ): Boolean = token === attachment && live(player) && profiles.findMembership(player) === membership

    private fun live(player: Player): Boolean = registered(player.uniqueId) === player && !player.isDead && enabled()
}
