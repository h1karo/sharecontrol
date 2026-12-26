// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions

import com.google.inject.Inject
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.restrictions.interaction.Producer
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionDecision
import ru.h1karo.sharecontrol.core.restrictions.interaction.directProduction
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.profileMode

internal class ProductionGuard
    @Inject
    constructor(
        private val profiles: ProfileAccess,
        private val uses: ProfileInventoryUses,
        private val access: PaperAccess,
        private val settings: PluginSettings,
        private val plugin: JavaPlugin,
        private val messages: MessageService,
    ) {
        fun check(
            player: Player?,
            action: ProductionAction,
            event: Cancellable,
        ) {
            if (player == null || !allowed(player, action)) {
                event.isCancelled = true
            }
        }

        fun allowed(
            player: Player,
            action: ProductionAction,
            silent: Boolean = false,
        ): Boolean {
            val decision = evaluate(player, action)
            if (decision == ProductionDecision.ALLOW) {
                uses.begin(player)
                return true
            }

            if (!silent && decision != ProductionDecision.UNAVAILABLE) {
                notify(player, decision)
            }

            return false
        }

        private fun evaluate(
            player: Player,
            action: ProductionAction,
        ): ProductionDecision {
            val actor = producer(player) ?: return ProductionDecision.UNAVAILABLE
            val permission = access.check(player, action.permission)
            return if (producer(player) == actor) {
                directProduction(actor.mode, settings.current.admitsCreative(player.world.name), permission)
            } else {
                ProductionDecision.UNAVAILABLE
            }
        }

        private fun producer(player: Player): Producer? {
            val state = profiles.state(player.uniqueId)
            val world = player.world
            val actor = Producer(player.gameMode.profileMode(), WorldId(world.uid))
            return actor.takeIf { it.ready(state, settings.current.admitsCreative(world.name)) }
        }

        private fun notify(
            player: Player,
            decision: ProductionDecision,
        ) {
            val key = if (decision == ProductionDecision.NO_PERMISSION) "denied" else "unsafe"
            val notice = Message(domain.name, key, emptyMap(), MessageCause.STANDALONE_NOTICE)
            deliverMessage(messages.resolve(notice, player.messageLocale()), player, plugin.logger)
        }

        companion object {
            val domain =
                MessageDomain(
                    name = "production",
                    resourceOwner = ProductionGuard::class.java,
                    expectedArguments = mapOf("unsafe" to emptySet(), "denied" to emptySet()),
                )
        }
    }
