// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.AbstractModule
import com.google.inject.Singleton
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class BlockOriginModule : AbstractModule() {
    override fun configure() {
        bind(BlockMarks::class.java).to(PaperBlockMarks::class.java).`in`(Singleton::class.java)
        bind(PendingBlockLookup::class.java)
            .to(PendingBlockChanges::class.java)
            .`in`(Singleton::class.java)
        binder().bindLifecycle(StartupStage.ATTACH, BlockOriginLifecycle::class.java)
    }
}
