// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.messages.MessageDomain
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
            .toInstance(ProductionGuard.domain)
        binder().bindLifecycle(StartupStage.ATTACH, ProductionLifecycle::class.java)
    }
}
