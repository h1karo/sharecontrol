// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.AbstractModule
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.policy.BlockPermissions
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class BlockOriginModule : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        actions.addBinding().toInstance(BlockPermissions.PLACE)
        actions.addBinding().toInstance(BlockPermissions.BYPASS_PROTECTION)

        bind(PaperBlockMarks::class.java).`in`(Singleton::class.java)
        bind(BlockMarks::class.java).to(PaperBlockMarks::class.java)
        bind(BlockMarkBatches::class.java).to(PaperBlockMarks::class.java)
        bind(PendingBlockLookup::class.java).to(PendingBlockChanges::class.java)
        binder().bindLifecycle(StartupStage.ATTACH, BlockOriginLifecycle::class.java)
    }
}
