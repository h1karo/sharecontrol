// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.delivery.component
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator.TransitionOutcome
import java.util.Collections
import java.util.IdentityHashMap

internal class LoginAdmission(
    private val profiles: ProfileCoordinator,
    private val access: PaperAccess,
    private val messages: MessageService,
) {
    private val refused = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>())

    fun quit(player: Player) {
        refused.remove(player)
    }

    fun finishRefusal(player: Player): Boolean {
        val pending = refused.remove(player)
        if (pending) {
            refuse(player)
        }

        return pending
    }

    fun enforceLoginAccess(
        player: Player,
        requestLoginMode: (Player, GameMode) -> ModeRequests.LoginResult,
    ) {
        val current = player.gameMode
        val unavailable = player.isDead || profiles.state(player.uniqueId).pendingOrQuarantined
        if (unavailable) {
            return
        }

        val admission = checkAndReportAccess(player, current)
        if (admission == ActionAccessResult.Allowed) {
            return
        }

        val fallback = findFallbackAndReportFailures(player, current)
        val result = fallback?.let { requestLoginMode(player, it) }
        if (result != ModeRequests.LoginResult.APPLIED) {
            refuse(player)
        }
    }

    private fun findFallbackAndReportFailures(
        player: Player,
        current: GameMode,
    ): GameMode? {
        for (mode in loginFallbacks) {
            if (mode == current) {
                continue
            }

            val result = checkAndReportAccess(player, mode)
            if (result == ActionAccessResult.Allowed) {
                return mode
            }
        }

        return null
    }

    private fun refuse(player: Player) {
        if (player.isDead) {
            // Complete the protected respawn and journal before disconnecting a vetoed login.
            refused.add(player)
            return
        }

        profiles.denyAdmission(player)
        val denial = ProfileMessages.modeDenied(TransitionOutcome.Refusal.DENIED)
        player.kick(messages.resolve(denial, player.messageLocale()).component())
    }

    private fun checkAndReportAccess(
        player: Player,
        mode: GameMode,
    ): ActionAccessResult = access.checkAndReportFailure(player, ProfilePermissions.forMode(mode.playerMode()))
}

private val loginFallbacks = listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.SPECTATOR)
