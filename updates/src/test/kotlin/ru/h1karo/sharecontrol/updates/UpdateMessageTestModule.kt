// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageLocaleProvider
import java.util.Locale

/** Supplies the update catalog and default server locale to isolated renderer tests. */
internal class UpdateMessageTestModule : AbstractModule() {
    override fun configure() {
        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(UPDATE_MESSAGE_DOMAIN)

        bind(MessageLocaleProvider::class.java).toInstance(MessageLocaleProvider { Locale.ENGLISH })
    }
}
