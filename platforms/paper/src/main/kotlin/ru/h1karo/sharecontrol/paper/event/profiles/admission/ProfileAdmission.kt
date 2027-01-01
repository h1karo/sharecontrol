// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.access.restrictsCreative
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator.TransitionOutcome
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileSession.Membership.WorldVisit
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
    private val continuations: AdmissionContinuations,
    private val requests: ModeRequests,
) {
    private val admission = LoginAdmission(profiles, access, messages)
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

    fun resume(
        player: Player,
        settledVisit: WorldVisit? = null,
    ) {
        val isCurrent = continuations.findLoginGuard(player) ?: return

        val loginMode = deferredLoginModes.find { it.player.refersTo(player) }?.mode
        deferredLoginModes.removeAll { it.expiredOrOwnedBy(player) }
        if (admission.finishRefusal(player)) {
            return
        }

        if (profiles.state(player.uniqueId).pendingOrQuarantined) {
            notify(player, ProfileMessages.unavailable())
        } else {
            continueLogin(player, loginMode, isCurrent, settledVisit)
        }
    }

    private fun continueLogin(
        player: Player,
        loginMode: GameMode?,
        isCurrent: () -> Boolean,
        settledVisit: WorldVisit?,
    ) {
        if (loginMode != null && loginMode != player.gameMode) {
            requests.requestLoginMode(player, loginMode)
        }

        // A nested setter may have left its own journal for the next tick.
        if (requests.disabled || player.isDead || !isCurrent()) {
            return
        }

        val joining = player in awaitingAdmission
        if (joining) {
            if (profiles.state(player.uniqueId).pendingOrQuarantined) {
                return
            }

            admission.enforceLoginAccess(player, isCurrent, requests::requestLoginMode)
        }

        if (isCurrent()) {
            val sameVisit = settledVisit != null && profiles.findMembership(player)?.visit === settledVisit
            if (!sameVisit) {
                enforceWorld(player, loginGuard = if (joining) isCurrent else null)
            }
        }
    }

    fun quit(player: Player) {
        admission.quit(player)
        awaitingAdmission.remove(player)
        deferredLoginModes.removeAll { it.expiredOrOwnedBy(player) }
        profiles.quit(player)
    }

    fun changedWorld(player: Player) {
        val membership = profiles.findMembership(player) ?: return
        membership.beginWorldVisit()

        // A nested world change must not bypass the personal admission still being decided.
        if (player !in awaitingAdmission) {
            enforceWorld(player)
        }
    }

    fun reportDenial(
        player: Player,
        outcome: TransitionOutcome.Refusal,
    ) {
        notify(player, ProfileMessages.modeDenied(outcome))
    }

    fun finishNextTick(
        player: Player,
        completion: ModeRequests.Completion.NextTick,
    ) {
        continuations.finishNextTick(player, completion) { claimed ->
            if (player in awaitingAdmission) {
                resume(player)
            } else if (completion.needsWorldCheck(claimed)) {
                enforceWorld(player)
            }
        }
    }

    private fun enforceWorld(
        player: Player,
        loginGuard: (() -> Boolean)? = null,
    ) {
        fun ready() = !player.isDead && !profiles.state(player.uniqueId).pendingOrQuarantined

        if (settings.restrictsCreative(player) && ready()) {
            if (player in inventoryUses) {
                continuations.retryWorldNextTick(player) {
                    if (loginGuard == null || player in awaitingAdmission) {
                        enforceWorld(player, loginGuard)
                    }
                }
                return
            }

            // ITEM_INTERACT_FINISH can defer the first login setter to respawn or another attempt's tick.
            player.clearActiveItem()
            val current = !requests.disabled && loginGuard?.invoke() != false
            if (!current || (loginGuard != null && !ready())) {
                return
            }

            requestSurvival(player, loginGuard)
        }

        // A veto of an actual setter consumes this login's world check.
        if (loginGuard?.invoke() == true) {
            awaitingAdmission.remove(player)
        }
    }

    private fun requestSurvival(
        player: Player,
        loginGuard: (() -> Boolean)?,
    ) {
        if (loginGuard != null && !settings.restrictsCreative(player)) {
            return
        }

        requests.requestSurvival(player, joining = loginGuard != null)
        if (!requests.disabled && loginGuard?.invoke() != false && settings.restrictsCreative(player)) {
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
