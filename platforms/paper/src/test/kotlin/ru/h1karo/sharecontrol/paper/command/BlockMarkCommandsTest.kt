// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration
import ru.h1karo.sharecontrol.paper.delivery.component
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.UUID
import java.util.logging.Logger

internal class BlockMarkCommandsTest {
    @TempDir
    lateinit var dataDirectory: Path

    @Test
    fun eachGrantDeniesOtherCommandsBeforeTargetOrStoreAccess() {
        val marks = RecordingMarks()
        val root = createRoot(marks)
        val commandNames = setOf("inspect", "mark", "unmark")
        assertEquals(commandNames, root.branchNames)

        for (granted in commandNames) {
            for (denied in commandNames - granted) {
                val context = Context(granted, Locale.forLanguageTag("ru-RU"))
                assertTrue(root.execute(context, listOf(denied)))
                assertEquals(0, context.lookups)
                assertEquals(
                    listOf("[ShareControl] §cДля этой команды требуется разрешение §fsharecontrol.command.$denied§c."),
                    context.replies,
                )
            }
        }

        assertEquals(0, marks.reads)
        assertTrue(marks.edits.isEmpty())

        val context = Context("inspect", Locale.ENGLISH)
        assertTrue(root.execute(context, listOf("inspect")))
        assertEquals(1, context.lookups)
        assertEquals(1, marks.reads)
        assertEquals(
            listOf("§7world (-2, 65, 17) §9stone§7. No mark is recorded. Ordinary breaking applies."),
            context.replies,
        )
    }

    @Test
    fun moderationCommandsAskThePlayerToRetryWhileTheTargetIsPending() {
        val marks = RecordingMarks()
        val pending = PendingBlockLookup { position -> position == found.position }
        val root = createRoot(marks, pending)

        for (command in listOf("inspect", "mark", "unmark")) {
            val context = Context(command, Locale.ENGLISH)

            assertTrue(root.execute(context, listOf(command)))
            assertEquals(1, context.lookups)
            assertEquals(
                listOf(
                    "§cBlock change at world (-2, 65, 17) §9stone§c is still being processed. " +
                        "Try this command again in a moment.",
                ),
                context.replies,
            )
        }

        assertEquals(0, marks.reads)
        assertTrue(marks.edits.isEmpty())
    }

    @Test
    fun authorizedConsoleAndPlayerWithoutBlockReceiveDistinctRepliesWithoutRead() {
        val marks = RecordingMarks()
        val root = createRoot(marks)
        val console = Context("inspect", Locale.ENGLISH, BlockCommandTarget.NoPlayer)
        val player = Context("inspect", Locale.ENGLISH, BlockCommandTarget.NoBlock)

        assertTrue(root.execute(console, listOf("inspect")))
        assertTrue(root.execute(player, listOf("inspect")))

        assertEquals(listOf("§cOnly a player can target a block."), console.replies)
        assertEquals(listOf("§cLook at a block within reach."), player.replies)
        assertEquals(0, marks.reads)
    }

    @Test
    fun staleInspectionIsReadOnlyAndEditsCompareTheFullRecord() {
        val marks = RecordingMarks()
        val revision = UUID.fromString("f264e542-e648-49ec-9006-df6da5141b68")
        val stale = BlockMark("glass", actor, revision)
        marks.current = BlockMarkReadResult.MaterialMismatch(stale)
        val root = createRoot(marks)
        val inspector = Context("inspect", Locale.ENGLISH)

        assertTrue(root.execute(inspector, listOf("inspect")))
        assertEquals(
            listOf(
                "§7world (-2, 65, 17) §9stone§7. Creative origin was recorded for " +
                    "§9${actor.playerId}§7 as §6glass§7. The materials differ. Breaking is blocked pending correction.",
            ),
            inspector.replies,
        )
        assertTrue(marks.edits.isEmpty())

        val editor = Context("mark", Locale.ENGLISH)
        assertTrue(root.execute(editor, listOf("mark")))
        assertEquals(listOf(BlockMarks.Expected.Present(stale) to BlockMarkEdit.Mark(actor)), marks.edits)
        assertEquals(
            listOf("§cThe block or mark at world (-2, 65, 17) for stone changed. Run /sc inspect again."),
            editor.replies,
        )
    }

    @Test
    fun refusesSinglePositionEditOfMultipartRecord() {
        val marks = RecordingMarks(BlockMarkEditResult.MultiPosition)
        val stale = BlockMark("red_bed", actor)
        marks.current = BlockMarkReadResult.MaterialMismatch(stale)
        val root = createRoot(marks)
        val marking = Context("mark", Locale.ENGLISH)
        val unmarking = Context("unmark", Locale.forLanguageTag("ru-RU"))

        assertTrue(root.execute(marking, listOf("mark")))
        assertTrue(root.execute(unmarking, listOf("unmark")))

        val expected = BlockMarks.Expected.Present(stale)
        assertEquals(listOf(expected to BlockMarkEdit.Mark(actor), expected to BlockMarkEdit.Clear), marks.edits)
        assertEquals(
            listOf(
                "§cThe block or mark at world (-2, 65, 17) for stone belongs to a multipart block. " +
                    "Editing one position is unavailable.",
            ),
            marking.replies,
        )
        assertEquals(
            listOf(
                "§cБлок или метка в world (-2, 65, 17) для stone относятся к составному блоку. " +
                    "Изменение одной позиции недоступно.",
            ),
            unmarking.replies,
        )
    }

    @Test
    fun inspectingUnreadableRecordReportsBlockedBreakingWithoutEditing() {
        val marks = RecordingMarks()
        marks.current = BlockMarkReadResult.Unavailable
        val root = createRoot(marks)
        val context = Context("inspect", Locale.ENGLISH)

        assertTrue(root.execute(context, listOf("inspect")))

        assertEquals(
            listOf("§7world (-2, 65, 17) §9stone§7. Mark data is unavailable. Breaking is blocked."),
            context.replies,
        )
        assertEquals(1, context.lookups)
        assertEquals(1, marks.reads)
        assertEquals(BlockMarkReadResult.Unavailable, marks.current)
        assertTrue(marks.edits.isEmpty())
    }

    @Test
    fun unmarkingUnreadableRecordNeverWrites() {
        val marks = RecordingMarks()
        marks.current = BlockMarkReadResult.Unavailable
        val root = createRoot(marks)
        val context = Context("unmark", Locale.ENGLISH)

        assertTrue(root.execute(context, listOf("unmark")))

        assertEquals(
            listOf("§cCannot edit the mark at world (-2, 65, 17) for stone. Mark data is unavailable."),
            context.replies,
        )
        assertTrue(marks.edits.isEmpty())
    }

    @Test
    fun technicalFailureAfterAnEmptyReadReportsUnavailableInsteadOfConflict() {
        val marks = RecordingMarks(failure = BlockMarkUnavailableException(IllegalStateException("write failed")))
        val root = createRoot(marks)
        val context = Context("mark", Locale.ENGLISH)

        assertTrue(root.execute(context, listOf("mark")))

        assertEquals(listOf(BlockMarks.Expected.Absent to BlockMarkEdit.Mark(actor)), marks.edits)
        assertEquals(
            listOf("§cCannot edit the mark at world (-2, 65, 17) for stone. Mark data is unavailable."),
            context.replies,
        )
    }

    @Test
    fun unmarkingStaleUnsupportedOreNeverWrites() {
        val ore = found.copy(materialKey = "gold_ore", isOre = true)
        val marks = RecordingMarks(observedMaterialKey = ore.materialKey)
        val stale = BlockMark("stone", actor)
        marks.current = BlockMarkReadResult.MaterialMismatch(stale)
        val root = createRoot(marks)
        val context = Context("unmark", Locale.ENGLISH, ore)

        assertTrue(root.execute(context, listOf("unmark")))

        assertEquals(
            listOf(
                "§cCannot clear the mismatched mark at world (-2, 65, 17). " +
                    "Ore gold_ore is ineligible in this world.",
            ),
            context.replies,
        )
        assertEquals(1, marks.reads)
        assertEquals(BlockMarkReadResult.MaterialMismatch(stale), marks.current)
        assertTrue(marks.edits.isEmpty())
    }

    private lateinit var messages: MessageService

    private fun createRoot(
        marks: BlockMarks,
        pending: PendingBlockLookup = PendingBlockLookup { false },
    ): RootCommand {
        Files.writeString(dataDirectory.resolve("config.yml"), TEST_CONFIGURATION)
        val config =
            object : AbstractModule() {
                override fun configure() {
                    bind(PluginSettings::class.java).to(PaperConfiguration::class.java)
                    bind(PendingBlockLookup::class.java).toInstance(pending)
                    Multibinder
                        .newSetBinder(binder(), MessageDomain::class.java)
                        .addBinding()
                        .toInstance(RulesMessages.domain)
                }

                @Provides
                @Singleton
                fun configuration(store: MessageCatalogStore): PaperConfiguration =
                    PaperConfiguration(dataDirectory, Logger.getAnonymousLogger(), store)

                @Provides
                fun messageSnapshotProvider(configuration: PaperConfiguration): MessageSnapshotProvider = configuration

                @Provides
                fun commands(
                    settings: PluginSettings,
                    authorizer: CommandAuthorizer,
                    pendingBlocks: PendingBlockLookup,
                ): BlockMarkCommands =
                    BlockMarkCommands(
                        marks,
                        settings,
                        pendingBlocks,
                        authorizer,
                        Logger.getAnonymousLogger(),
                    )
            }

        val injector = Guice.createInjector(CommandsModule(), MessagesModule(), BlockMarkCommandsModule(), config)
        injector.getInstance(PaperConfiguration::class.java).initialize()
        messages = injector.getInstance(MessageService::class.java)
        return injector.getInstance(RootCommand::class.java)
    }

    private inner class Context(
        granted: String,
        private val locale: Locale,
        private val target: BlockCommandTarget = found,
    ) : BlockCommandContext {
        val replies = mutableListOf<String>()
        var lookups = 0
            private set

        private val grantedNode = "sharecontrol.command.$granted"

        override fun checkPermissionAndReportFailure(permission: String): Boolean = permission == grantedNode

        override fun reply(message: Message) {
            val component = messages.resolve(message, locale).component()
            replies += LegacyComponentSerializer.legacySection().serialize(component)
        }

        override fun findBlockTarget(): BlockCommandTarget {
            lookups++
            return target
        }
    }

    private class RecordingMarks(
        private val editResult: BlockMarkEditResult.Stored? = null,
        private val observedMaterialKey: String = found.materialKey,
        private val failure: BlockMarkUnavailableException? = null,
    ) : BlockMarks {
        var current: BlockMarkReadResult = BlockMarkReadResult.Unmarked
        val edits = mutableListOf<Pair<BlockMarks.Expected, BlockMarkEdit>>()
        var reads = 0
            private set

        override fun read(
            position: BlockPosition,
            observedMaterialKey: String,
        ): BlockMarkReadResult {
            assertEquals(found.position, position)
            assertEquals(this.observedMaterialKey, observedMaterialKey)
            reads++
            return current
        }

        override fun editBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            expectedMark: BlockMarks.Expected,
            edit: BlockMarkEdit,
        ): BlockMarkEditResult.Stored {
            assertEquals(found.position, position)
            assertEquals(this.observedMaterialKey, observedMaterialKey)
            edits += expectedMark to edit
            failure?.let { throw it }
            return editResult ?: throw BlockMarkConflictException(BlockMarkConflictException.Reason.MARK_CHANGED)
        }

        override fun recordPlacement(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
            expectedMark: BlockMarks.Expected,
        ): Unit = error("Commands do not place blocks")

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMark: BlockMark,
        ): Unit = error("Commands must edit conditionally")
    }

    private companion object {
        val TEST_CONFIGURATION =
            """
            config-version: 1
            locale:
              console: en
              default: en
              mode: auto
            defaults:
              marked-block-break: protect
              creative-materials:
                - stone
            worlds: {}
            """.trimIndent()

        val actor = BlockAttribution(UUID.fromString("60ec8d02-332b-4228-b231-330fe4f64628"))
        val found =
            BlockCommandTarget.Found(
                position = BlockPosition(WorldId.parse("b5b6215d-10d7-4b9d-9e45-e5d7ee035737"), -2, 65, 17),
                worldName = "world",
                materialKey = "stone",
                actorName = "Moderator",
                actor = actor,
                isOre = false,
            )
    }
}
