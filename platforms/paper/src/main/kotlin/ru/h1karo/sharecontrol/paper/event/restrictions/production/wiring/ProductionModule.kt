// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.wiring

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.multibindings.Multibinder
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionGuard
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionNotice
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class ProductionModule : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        for (action in ProductionAction.entries) {
            actions.addBinding().toInstance(action.permission)
        }

        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(domain)
        binder().bindLifecycle(StartupStage.ATTACH, ProductionLifecycle::class.java)
    }

    @Provides
    fun notices(
        messages: MessageService,
        plugin: JavaPlugin,
    ): ProductionNotice =
        ProductionNotice { player, key ->
            val notice = Message(domain.name, key, emptyMap(), Message.Cause.STANDALONE_NOTICE)
            deliverMessage(messages.resolve(notice, player.messageLocale()), player, plugin.logger)
        }

    private companion object {
        val domain =
            MessageDomain(
                name = "production",
                resourceOwner = ProductionGuard::class.java,
                expectedArguments = mapOf("unsafe" to emptySet(), "denied" to emptySet()),
            )
    }
}
