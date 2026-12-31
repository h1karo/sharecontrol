// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import com.google.inject.name.Names
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.nio.file.Path
import java.util.logging.Logger

internal class BlockCommandFixture(
    private val directory: Path,
    private val marks: BlockMarks,
    private val pending: PendingBlockLookup,
    private val logger: Logger,
) : AbstractModule() {
    override fun configure() {
        bind(PluginSettings::class.java).to(PaperConfiguration::class.java)
        bind(PendingBlockLookup::class.java).toInstance(pending)
        bind(BlockMarks::class.java).toInstance(marks)
        bind(InspectBlockMark::class.java).toInstance(InspectBlockMark(marks))
        bind(Logger::class.java)
            .annotatedWith(Names.named("sharecontrol.commands"))
            .toInstance(logger)
        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(RulesMessages.domain)
    }

    @Provides
    @Singleton
    fun configuration(store: MessageCatalogStore): PaperConfiguration = PaperConfiguration(directory, logger, store)

    @Provides
    fun messageSnapshotProvider(configuration: PaperConfiguration): MessageSnapshotProvider = configuration
}
