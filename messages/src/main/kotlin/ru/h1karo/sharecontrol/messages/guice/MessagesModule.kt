// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.guice

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore

/** Binds one renderer and packaged reference for the current plugin enablement. */
class MessagesModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), MessageDomain::class.java)
    }

    @Provides
    @Singleton
    @JvmSuppressWildcards
    internal fun provideCatalogStore(domains: Set<MessageDomain>): MessageCatalogStore = MessageCatalogStore(domains)

    @Provides
    @Singleton
    @JvmSuppressWildcards
    internal fun provideMessageService(snapshots: MessageSnapshotProvider): MessageService = MessageService(snapshots)
}
