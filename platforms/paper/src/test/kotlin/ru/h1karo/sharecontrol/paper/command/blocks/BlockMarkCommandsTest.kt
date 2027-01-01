// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import com.google.inject.Guice
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.command.CommandSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.command.PaperCommands
import ru.h1karo.sharecontrol.paper.command.invocation
import ru.h1karo.sharecontrol.paper.command.registration.BlockMarkCommandsModule
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration
import ru.h1karo.sharecontrol.paper.delivery.component
import java.nio.file.Files
import java.nio.file.Path
import java.util.IdentityHashMap
import java.util.Locale
import java.util.UUID
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class BlockMarkCommandsTest {
    @TempDir
    lateinit var dataDirectory: Path

    @ParameterizedTest
    @ValueSource(strings = ["inspect", "mark", "unmark"])
    fun eachGrantDeniesOtherCommandsBeforeTargetOrStoreAccess(granted: String) {
        val marks = RecordingMarks()
        val root = createRoot(marks)
        val commandNames = setOf("inspect", "mark", "unmark")
        assertEquals(commandNames, root.branchNames)

        for (denied in commandNames - granted) {
            val context = Context(granted, Locale.forLanguageTag("ru-RU"))
            assertTrue(root.execute(context, listOf(denied)))
            assertEquals(0, context.lookups)
            assertEquals(
                listOf("[ShareControl] §cДля этой команды требуется разрешение §fsharecontrol.command.$denied§c."),
                context.replies,
            )
        }

        assertEquals(0, marks.reads)
        assertTrue(marks.edits.isEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["inspect", "mark", "unmark"])
    fun unexpectedArgumentStopsBeforePermissionAndTarget(command: String) {
        val marks = RecordingMarks()
        val root = createRoot(marks)
        val context = Context(command, Locale.ENGLISH)

        assertFalse(root.execute(context, listOf(command, "extra")))

        assertTrue(context.permissions.isEmpty())
        assertTrue(context.replies.isEmpty())
        assertEquals(0, context.lookups)
        assertEquals(0, marks.reads)
        assertTrue(marks.edits.isEmpty())
    }

    @Test
    fun grantedInspectionReadsTheTargetOnce() {
        val marks = RecordingMarks()
        val root = createRoot(marks)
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
        assertTrue(logs.isEmpty())
        assertEquals(listOf(BlockMarks.Expected.Present(stale) to BlockMarkEdit.Mark(actor)), marks.edits)
        assertEquals(
            listOf("§cThe block or mark at world (-2, 65, 17) for stone changed. Run /sc inspect again."),
            editor.replies,
        )
    }

    @Test
    fun refusesSinglePositionEditOfMultipartRecord() {
        val conflict = BlockMarkConflictException(BlockMarkConflictException.Reason.MULTIPLE_POSITIONS)
        val marks = RecordingMarks(failure = conflict)
        val stale = BlockMark("red_bed", actor)
        marks.current = BlockMarkReadResult.MaterialMismatch(stale)
        val root = createRoot(marks)
        val marking = Context("mark", Locale.ENGLISH)
        val unmarking = Context("unmark", Locale.forLanguageTag("ru-RU"))

        assertTrue(root.execute(marking, listOf("mark")))
        assertTrue(root.execute(unmarking, listOf("unmark")))

        assertTrue(logs.isEmpty())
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
    fun knownMultipartRecordStopsBeforeTheStoreEdit() {
        val marks = RecordingMarks()
        marks.current = BlockMarkReadResult.MaterialMismatch(BlockMark("white_bed", actor))
        val root = createRoot(marks)

        for (command in listOf("mark", "unmark")) {
            val context = Context(command, Locale.ENGLISH)
            assertTrue(root.execute(context, listOf(command)))
            assertTrue(context.replies.single().contains("belongs to a multipart block"))
        }

        assertTrue(marks.edits.isEmpty())
        assertTrue(logs.isEmpty())
    }

    @Test
    fun deniedMaterialReportsTheWorldRuleWithoutWriting() {
        val ore = found.copy(materialKey = "diamond_ore", isOre = true)
        val marks = RecordingMarks(observedMaterialKey = ore.materialKey)
        val root = createRoot(marks)
        val context = Context("mark", Locale.ENGLISH, ore)

        assertTrue(root.execute(context, listOf("mark")))

        assertEquals(listOf("§cCreative building with §6diamond_ore§c is disabled in this world."), context.replies)
        assertTrue(marks.edits.isEmpty())
        assertTrue(logs.isEmpty())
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
        val failure = BlockMarkUnavailableException(IllegalStateException("write failed"))
        val marks = RecordingMarks(failure = failure)
        val root = createRoot(marks)
        val context = Context("mark", Locale.ENGLISH)

        assertTrue(root.execute(context, listOf("mark")))

        assertEquals(Level.WARNING, logs.single().level)
        assertEquals(failure, logs.single().thrown)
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

    @Test
    fun onlyACompletedChangeReportsAnEdit() {
        val mark = BlockMark("stone", actor)
        val marks = RecordingMarks(BlockMarkWriteResult.Changed(before = null, after = mark))
        val root = createRoot(marks)
        val context = Context("mark", Locale.ENGLISH)

        assertTrue(root.execute(context, listOf("mark")))
        marks.current = BlockMarkReadResult.Marked(mark)
        marks.editResult = BlockMarkWriteResult.Unchanged
        assertTrue(root.execute(context, listOf("mark")))

        assertEquals(
            listOf(
                "§7world (-2, 65, 17) §9stone§7. Recorded a Creative-origin mark. Changed: 1.",
                "§7world (-2, 65, 17) §9stone§7. Already marked. Changed: 0.",
            ),
            context.replies,
        )
        assertTrue(logs.single().message.contains("Moderator"))
        assertTrue(logs.single().message.contains(actor.playerId.toString()))
        assertTrue(logs.single().message.endsWith("null -> $mark"))
    }

    @Test
    fun replacingAStaleMarkLogsBothCompleteRecords() {
        val builder = BlockAttribution(UUID.fromString("a6336062-9ecd-466d-8be5-1226e4a6ad79"))
        val stale = BlockMark("glass", builder, UUID.fromString("deee749c-dbb6-4766-8a61-56bcfd1a4361"))
        val replacement = BlockMark("stone", actor, UUID.fromString("54ef7ba8-13b1-4027-a8c0-6a78c242b450"))
        val marks = RecordingMarks(BlockMarkWriteResult.Changed(before = stale, after = replacement))
        marks.current = BlockMarkReadResult.MaterialMismatch(stale)
        val root = createRoot(marks)
        val context = Context("mark", Locale.ENGLISH)

        assertTrue(root.execute(context, listOf("mark")))

        assertEquals(
            listOf("§7world (-2, 65, 17) §9stone§7. Recorded a Creative-origin mark. Changed: 1."),
            context.replies,
        )
        assertTrue(logs.single().message.endsWith("$stale -> $replacement"))
    }

    @Test
    fun onlyTheFirstClearLogsRemoval() {
        val mark = BlockMark("stone", actor)
        val marks = RecordingMarks(BlockMarkWriteResult.Changed(before = mark, after = null))
        marks.current = BlockMarkReadResult.Marked(mark)
        val root = createRoot(marks)
        val context = Context("unmark", Locale.forLanguageTag("ru-RU"))

        assertTrue(root.execute(context, listOf("unmark")))
        marks.current = BlockMarkReadResult.Unmarked
        marks.editResult = BlockMarkWriteResult.Unchanged
        assertTrue(root.execute(context, listOf("unmark")))

        assertEquals(
            listOf(
                "§7world (-2, 65, 17) §9stone§7. Метка удалена. Изменено: 1.",
                "§7world (-2, 65, 17) §9stone§7. Метки уже нет. Изменено: 0.",
            ),
            context.replies,
        )
        assertTrue(logs.single().message.endsWith("$mark -> null"))
    }

    private val targets = IdentityHashMap<CommandSender, Context>()
    private val logs = mutableListOf<LogRecord>()
    private val logger = Logger.getAnonymousLogger()
    private lateinit var messages: MessageService

    private fun createRoot(
        marks: BlockMarks,
        pending: PendingBlockLookup = PendingBlockLookup { false },
    ): PaperCommands {
        Files.writeString(dataDirectory.resolve("config.yml"), TEST_CONFIGURATION)
        val config = BlockCommandFixture(dataDirectory, marks, pending, logger)
        val commands = BlockMarkCommandsModule { sender -> targets.getValue(sender).resolveTarget() }
        val injector = Guice.createInjector(CommandsModule(), MessagesModule(), commands, config)
        injector.getInstance(PaperConfiguration::class.java).initialize()
        messages = injector.getInstance(MessageService::class.java)
        logger.addHandler(
            object : Handler() {
                override fun publish(record: LogRecord) {
                    logs += record
                }

                override fun flush() = Unit

                override fun close() = Unit
            },
        )
        return injector.getInstance(PaperCommands::class.java)
    }

    private fun PaperCommands.execute(
        context: Context,
        arguments: List<String>,
    ): Boolean {
        val invocation = context.invocation()
        targets[invocation.sender] = context
        return execute(invocation, arguments)
    }

    private inner class Context(
        granted: String,
        private val locale: Locale,
        private val target: BlockCommandTarget = found,
    ) : CommandContext {
        val replies = mutableListOf<String>()
        var lookups = 0
            private set

        private val grantedNode = "sharecontrol.command.$granted"
        val permissions = mutableListOf<String>()

        override fun checkPermissionAndReportFailure(permission: String): Boolean {
            permissions += permission
            return permission == grantedNode
        }

        override fun reply(message: Message) {
            val component = messages.resolve(message, locale).component()
            replies += LegacyComponentSerializer.legacySection().serialize(component)
        }

        fun resolveTarget(): BlockCommandTarget {
            lookups++
            return target
        }
    }

    private class RecordingMarks(
        var editResult: BlockMarkWriteResult? = null,
        private val observedMaterialKey: String = found.materialKey,
        private val failure: RuntimeException? = null,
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
        ): BlockMarkWriteResult {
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
        val world = WorldId.parse("b5b6215d-10d7-4b9d-9e45-e5d7ee035737")
        val found =
            BlockCommandTarget.Found(
                position = BlockPosition(world, x = -2, y = 65, z = 17),
                worldName = "world",
                materialKey = "stone",
                actorName = "Moderator",
                actor = actor,
                isOre = false,
            )
    }
}
