// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileMembership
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

    class Guard(
        val membership: ProfileMembership,
        private val current: () -> Boolean,
    ) : () -> Boolean {
        override fun invoke(): Boolean = current()

        /** A new world check supersedes cleanup and reserved retries, even within the same visit. */
        fun beginWorldCheck(joining: Boolean): () -> Boolean {
            val check = membership.visits.current.beginCheck()
            return { current() && (joining || membership.visits.current.check === check) }
        }
    }

    /** A setter may detach and reattach the feature without replacing the player or membership. */
    fun findGuard(player: Player): Guard? {
        val token = attachment
        val membership = profiles.findMembership(player)
        if (token == null || membership == null) {
            return null
        }

        // Death during dispatch still needs a refusal on respawn.
        return Guard(membership) { currentLogin(token, player, membership) }
    }

    fun finishNextTick(
        player: Player,
        completion: ModeRequests.Completion.NextTick,
        continueAdmission: (ProfileMembership.Attempt?) -> Unit,
    ) {
        val token = attachment ?: return
        val membership = completion.attempt.membership
        nextTick {
            if (current(token, player, membership)) {
                val claimed = profiles.finish(player, completion.attempt)

                // Respawn may have finished the attempt. Only the current login may resume.
                if (current(token, player, membership)) {
                    continueAdmission(claimed)
                }

                recoverIfCurrent(token, player, membership)
            }
        }
    }

    fun retryWorldNextTick(
        player: Player,
        isCurrent: () -> Boolean,
        checkWorld: () -> Unit,
    ) {
        val token = attachment ?: return
        val membership = profiles.findMembership(player) ?: return
        nextTick {
            if (isCurrent() && !player.isDead) {
                checkWorld()
            }

            // Temporary item recovery belongs to the login even if this visit has ended.
            recoverIfCurrent(token, player, membership)
        }
    }

    private fun recoverIfCurrent(
        token: Any,
        player: Player,
        membership: ProfileMembership,
    ) {
        if (current(token, player, membership)) {
            scheduleRecovery(player)
        }
    }

    private fun current(
        token: Any,
        player: Player,
        membership: ProfileMembership,
    ): Boolean = currentLogin(token, player, membership) && !player.isDead

    private fun currentLogin(
        token: Any,
        player: Player,
        membership: ProfileMembership,
    ): Boolean = token === attachment && registeredAndEnabled(player) && profiles.findMembership(player) === membership

    private fun registeredAndEnabled(player: Player): Boolean = registered(player.uniqueId) === player && enabled()
}
