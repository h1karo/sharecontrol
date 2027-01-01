// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule

internal fun modeMessages(): MessageService {
    val injector =
        Guice.createInjector(
            MessagesModule(),
            object : AbstractModule() {
                override fun configure() {
                    Multibinder
                        .newSetBinder(binder(), MessageDomain::class.java)
                        .addBinding()
                        .toInstance(ProfileMessages.domain)
                }

                @Provides
                @Singleton
                fun snapshots(store: MessageCatalogStore): MessageSnapshotProvider {
                    val snapshot = store.loadPackaged(LocaleSettings())
                    return MessageSnapshotProvider { snapshot }
                }
            },
        )
    return injector.getInstance(MessageService::class.java)
}
