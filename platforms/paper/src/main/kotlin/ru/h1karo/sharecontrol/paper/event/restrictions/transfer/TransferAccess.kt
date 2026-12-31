// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import com.google.inject.Inject
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferDecision
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferRequest
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode

internal class TransferAccess
    @Inject
    constructor(
        private val profiles: ProfileAccess,
        private val settings: PluginSettings,
        private val access: PaperAccess,
    ) {
        fun decide(
            player: Player,
            transfer: Transfer,
            other: Player? = null,
        ): TransferDecision {
            val participants = listOfNotNull(player, other)
            val world = player.world
            val states = participants.associateWith { profiles.state(it.uniqueId) }

            fun unavailable(
                actor: Player,
                state: ProfileState,
            ): Boolean {
                val viewing = actor === player && transfer.isViewingStorage && state.activeMode == ProfileMode.SPECTATOR
                return actor.world !== world || !ready(actor, state, viewing)
            }

            if (states.any { (actor, state) -> unavailable(actor, state) }) {
                return TransferDecision.DENY
            }

            var decision = TransferDecision.ALLOW
            for ((actor, state) in states) {
                decision = evaluate(actor, state, transfer)
                if (decision != TransferDecision.ALLOW) {
                    break
                }
            }

            // Permission callbacks may synchronously change worlds or start a profile switch.
            val changed =
                states.any { (actor, state) ->
                    profiles.state(actor.uniqueId) != state || unavailable(actor, state)
                }
            return if (changed) TransferDecision.DENY else decision
        }

        private fun ready(
            player: Player,
            state: ProfileState,
            viewing: Boolean,
        ): Boolean {
            if (state.pendingOrQuarantined || !player.isOnline) {
                return false
            }

            val usable = state.usableProfile || viewing
            return usable && state.activeMode == player.gameMode.playerMode() && admits(player, state)
        }

        private fun admits(
            player: Player,
            state: ProfileState,
        ): Boolean {
            if (state.activeMode != ProfileMode.CREATIVE) {
                return true
            }

            return settings.current.worlds.admitsCreative(player.world.name)
        }

        private fun evaluate(
            actor: Player,
            state: ProfileState,
            transfer: Transfer,
        ): TransferDecision {
            val grants =
                if (state.activeMode == ProfileMode.CREATIVE) {
                    transfer.required.associateWith { access.checkAndReportFailure(actor, it.permission) }
                } else {
                    emptyMap()
                }
            return TransferRequest(actor.uniqueId, state, admits(actor, state), transfer, grants).decide()
        }
    }
