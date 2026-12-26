// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import com.google.inject.AbstractModule
import com.google.inject.Inject
import com.google.inject.multibindings.Multibinder
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferGrant
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class TransferModule : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        for (grant in TransferGrant.entries) {
            actions.addBinding().toInstance(grant.permission)
        }

        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(MessageDomain("transfers", TransferModule::class.java, mapOf("denied" to emptySet())))
        binder().bindLifecycle(StartupStage.ATTACH, TransferLifecycle::class.java)
    }
}

internal val transferDenied = Message("transfers", "denied", emptyMap(), MessageCause.STANDALONE_NOTICE)

internal class TransferLifecycle
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val menus: MenuListener,
        private val items: ItemListener,
    ) : LifecycleComponent {
        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                plugin.server.pluginManager.registerEvents(menus, plugin)
                plugin.server.pluginManager.registerEvents(items, plugin)
            } catch (failure: Throwable) {
                stop()
                throw failure
            }
        }

        override fun stop() {
            HandlerList.unregisterAll(menus)
            HandlerList.unregisterAll(items)
            menus.clear()
        }
    }
