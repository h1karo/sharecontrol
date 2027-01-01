// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production

import com.google.inject.Inject
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.restrictions.interaction.DirectProduction
import ru.h1karo.sharecontrol.core.restrictions.interaction.DirectProduction.Decision
import ru.h1karo.sharecontrol.core.restrictions.interaction.DirectProduction.Decision.Refusal
import ru.h1karo.sharecontrol.core.restrictions.interaction.Producer
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses

internal class ProductionGuard
    @Inject
    constructor(
        private val profiles: ProfileAccess,
        private val uses: ProfileInventoryUses,
        private val access: PaperAccess,
        private val settings: PluginSettings,
        private val notices: ProductionNotice,
    ) {
        class Refused(
            val reason: Refusal,
        ) : RuntimeException(reason.denial?.cause)

        /**
         * Authorizes this action and reserves the player's inventory through the start of tick end.
         * Earlier reservations stand even if another action or the origin check subsequently fails.
         *
         * @throws Refused if the profile, permission or source prevents production.
         */
        fun authorizeAndReserve(
            player: Player,
            action: ProductionAction,
        ) {
            when (val decision = decideAndReportFailure(player, action)) {
                Decision.Allow -> uses.reserveUntilTickEnd(player)
                is Refusal -> throw Refused(decision)
            }
        }

        /**
         * Reserves each action in encounter order, stopping at the first refusal.
         * @throws Refused if any action is denied. Earlier reservations remain active.
         */
        fun authorizeAndReserve(
            player: Player,
            actions: Set<ProductionAction>,
        ) {
            for (action in actions) {
                authorizeAndReserve(player, action)
            }
        }

        fun reserveOrCancel(
            player: Player?,
            action: ProductionAction,
            event: Cancellable,
        ) {
            if (player == null) {
                event.isCancelled = true
                return
            }

            try {
                authorizeAndReserve(player, action)
            } catch (failure: Refused) {
                sendRefusalNotice(player, failure)
                event.isCancelled = true
            }
        }

        fun sendRefusalNotice(
            player: Player,
            failure: Refused,
        ) {
            val key =
                when (failure.reason) {
                    is Refusal.Unavailable -> return
                    is Refusal.NoPermission -> "denied"
                    Refusal.UnsafeSource -> "unsafe"
                }
            notices.send(player, key)
        }

        private fun decideAndReportFailure(
            player: Player,
            action: ProductionAction,
        ): Decision {
            val actor = findProducer(player) ?: return Refusal.Unavailable()
            val permission = access.checkAndReportFailure(player, action.permission)
            return if (findProducer(player) == actor) {
                val admitsCreative = settings.current.worlds.admitsCreative(player.world.name)
                DirectProduction.decide(actor.mode, admitsCreative, permission)
            } else {
                DirectProduction.decide(null, admitsCreative = false, permission = permission)
            }
        }

        private fun findProducer(player: Player): Producer? {
            val state = profiles.state(player.uniqueId)
            val world = player.world
            val actor = Producer(player.gameMode.playerMode(), WorldId(world.uid))
            return actor.takeIf { it.ready(state, settings.current.worlds.admitsCreative(world.name)) }
        }
    }
