// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

/** Binds one renderer and catalog lifecycle for the current plugin enablement. */
class MessagesModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), MessageDomain::class.java)
        binder().bindLifecycle(StartupStage.LOAD, MessagesLifecycle::class.java)
    }

    @Provides
    @Singleton
    @JvmSuppressWildcards
    internal fun provideCatalogStore(domains: Set<MessageDomain>): MessageCatalogStore = MessageCatalogStore(domains)

    @Provides
    @Singleton
    @JvmSuppressWildcards
    internal fun provideMessageService(
        store: MessageCatalogStore,
        localeProvider: MessageLocaleProvider,
    ): MessageService = MessageService(store, localeProvider)

    @Provides
    @Singleton
    fun provideCommandAuthorizer(messages: MessageService): CommandAuthorizer = CommandAuthorizer(messages)

    @Provides
    @Singleton
    internal fun provideMessagesLifecycle(store: MessageCatalogStore): MessagesLifecycle = MessagesLifecycle(store)
}
