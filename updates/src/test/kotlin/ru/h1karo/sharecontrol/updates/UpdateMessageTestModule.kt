// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import java.util.Locale

/** Supplies the update catalog and default server locale to isolated renderer tests. */
internal class UpdateMessageTestModule : AbstractModule() {
    override fun configure() {
        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(UPDATE_MESSAGE_DOMAIN)
    }

    @Provides
    @Singleton
    fun snapshots(store: MessageCatalogStore): MessageSnapshotProvider {
        val locales =
            LocaleSettings(
                console = Locale.ENGLISH,
                default = Locale.ENGLISH,
                mode = LocaleSettings.Mode.AUTO,
            )
        val snapshot = store.loadPackaged(locales)
        return MessageSnapshotProvider { snapshot }
    }
}
