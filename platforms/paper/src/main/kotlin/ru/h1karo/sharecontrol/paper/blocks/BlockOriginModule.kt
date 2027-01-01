// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockPermissions
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarkBatches
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarks
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PaperPlacementItemChecks
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemChecks
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class BlockOriginModule : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        actions.addBinding().toInstance(BlockPermissions.PLACE)
        actions.addBinding().toInstance(BlockPermissions.BYPASS_PROTECTION)

        bind(PaperBlockMarks::class.java).`in`(Singleton::class.java)
        bind(BlockMarks::class.java).to(PaperBlockMarks::class.java)
        bind(PaperBlockMarkBatches::class.java).`in`(Singleton::class.java)
        bind(BlockMarkBatches::class.java).to(PaperBlockMarkBatches::class.java)
        bind(PlacementItemChecks.Resolver::class.java).toInstance(PaperPlacementItemChecks)
        bind(MovementJournal::class.java).`in`(Singleton::class.java)
        bind(PendingBlockLookup::class.java).to(PendingBlockChanges::class.java)
        binder().bindLifecycle(StartupStage.ATTACH, BlockOriginLifecycle::class.java)
    }

    @Provides
    fun provideRegistration(plugin: JavaPlugin): ListenerGroup.Registration = ListenerGroup.registration(plugin)

    @Provides
    @Singleton
    fun provideInspection(marks: BlockMarks): InspectBlockMark = InspectBlockMark(marks)

    @Provides
    @Singleton
    fun providePendingChanges(
        plugin: JavaPlugin,
        journal: MovementJournal,
    ): PendingBlockChanges = PendingBlockChanges(plugin, journal)
}
