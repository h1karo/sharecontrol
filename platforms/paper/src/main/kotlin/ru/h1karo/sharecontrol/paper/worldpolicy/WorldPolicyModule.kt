// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class WorldPolicyModule : AbstractModule() {
    override fun configure() {
        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(RulesMessages.domain)

        binder().bindLifecycle(StartupStage.ATTACH, WorldPolicyLifecycle::class.java)
    }
}
