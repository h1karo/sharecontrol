// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.profiles.TransitionOutcome
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.access.restrictsCreative
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileSession
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.IdentityHashMap
import java.util.logging.Logger

@Suppress("LongParameterList")
internal class ProfileAdmission(
    private val profiles: ProfileCoordinator,
    private val settings: PluginSettings,
    access: PaperAccess,
    private val messages: MessageService,
    private val logger: Logger,
    private val inventoryUses: ProfileInventoryUses,
    private val nextTick: (Player, () -> Unit) -> Unit,
) {
    private val admission = LoginAdmission(profiles, access, messages)
    private val requests = ModeRequests(profiles, settings, access, inventoryUses)
    private val awaitingAdmission = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>())
    private val deferredLoginModes = mutableListOf<Assignment>()

    fun defer(
        player: Player,
        mode: GameMode,
    ) {
        deferredLoginModes.removeAll { it.expiredOrOwnedBy(player) }
        deferredLoginModes += Assignment(WeakReference(player), mode)
    }

    // Until join handlers finish installing permissions, the missing session keeps profile actions blocked.
    fun join(player: Player) {
        if (!player.isOnline) {
            return
        }

        awaitingAdmission += player
        profiles.join(player)
        if (!player.isDead) {
            resume(player)
        }
    }

    fun resume(player: Player) {
        if (!profiles.ownsSession(player)) {
            return
        }

        val loginMode = deferredLoginModes.find { it.player.refersTo(player) }?.mode
        deferredLoginModes.removeAll { it.expiredOrOwnedBy(player) }
        if (admission.finishRefusal(player)) {
            return
        }

        if (profiles.state(player.uniqueId).pendingOrQuarantined) {
            notify(player, ProfileMessages.unavailable())
        } else {
            continueLogin(player, loginMode)
        }
    }

    private fun continueLogin(
        player: Player,
        loginMode: GameMode?,
    ) {
        if (loginMode != null && loginMode != player.gameMode) {
            requests.requestLoginMode(player, loginMode)
        }

        if (!player.isDead) {
            val joining = player in awaitingAdmission
            if (joining) {
                admission.enforceLoginAccess(player, requests::requestLoginMode)
            }

            enforceWorld(player, joining)
            awaitingAdmission.remove(player)
        }
    }

    fun quit(player: Player) {
        admission.quit(player)
        awaitingAdmission.remove(player)
        deferredLoginModes.removeAll { it.expiredOrOwnedBy(player) }
        profiles.quit(player)
    }

    fun changedWorld(player: Player) {
        // A nested world change must not bypass the personal admission still being decided.
        if (player !in awaitingAdmission && profiles.ownsSession(player)) {
            enforceWorld(player)
        }
    }

    fun prepareModeChange(
        player: Player,
        mode: GameMode,
        pluginRequest: Boolean,
    ): ModeRequests.Decision = requests.prepareModeChange(player, mode, pluginRequest)

    fun reportDenial(
        player: Player,
        outcome: TransitionOutcome,
    ) {
        notify(player, ProfileMessages.modeDenied(outcome))
    }

    fun finishNextTick(
        player: Player,
        decision: ModeRequests.Decision,
    ) {
        val attempt = decision.attempt ?: return
        nextTick(player) {
            if (profiles.findPendingAttempt(player) === attempt) {
                profiles.finish(player)
            }

            // Respawn may have settled this attempt before a policy change. Never retry a vetoed fallback.
            if (decision.origin != ModeRequests.Origin.WORLD) {
                enforceWorld(player, attempt = attempt)
            }
        }
    }

    private fun enforceWorld(
        player: Player,
        joining: Boolean = false,
        attempt: ProfileSession.Attempt? = null,
    ) {
        val current = attempt == null || profiles.ownsSession(player, attempt)
        val restricted = current && settings.restrictsCreative(player) && !player.isDead
        if (!restricted || profiles.state(player.uniqueId).pendingOrQuarantined) {
            return
        }

        if (player in inventoryUses) {
            nextTick(player) { enforceWorld(player, joining, attempt) }
            return
        }

        requests.requestSurvival(player, joining)
        if (settings.restrictsCreative(player)) {
            notify(player, ProfileMessages.worldRestricted())
        }
    }

    private fun notify(
        player: Player,
        message: Message,
    ) {
        deliverMessage(messages.resolve(message, player.messageLocale()), player, logger)
    }

    private class Assignment(
        val player: WeakReference<Player>,
        val mode: GameMode,
    ) {
        fun expiredOrOwnedBy(owner: Player): Boolean = player.refersTo(null) || player.refersTo(owner)
    }
}
