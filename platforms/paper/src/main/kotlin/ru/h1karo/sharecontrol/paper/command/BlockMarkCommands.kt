// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.Inject
import com.google.inject.Singleton
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.ClearBlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.edit.SetBlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import java.util.logging.Logger

@Singleton
internal class BlockMarkCommands(
    private val marks: BlockMarks,
    private val settings: PluginSettings,
    private val pendingBlocks: PendingBlockLookup,
    private val authorizer: CommandAuthorizer,
    private val logger: Logger,
) {
    @Inject
    constructor(
        marks: BlockMarks,
        settings: PluginSettings,
        pendingBlocks: PendingBlockLookup,
        authorizer: CommandAuthorizer,
        plugin: JavaPlugin,
    ) : this(marks, settings, pendingBlocks, authorizer, plugin.logger)

    private val failures = MarkStorageDiagnostics()
    private val inspectBlockMark = InspectBlockMark(marks)
    private val clearBlockMark = ClearBlockMark(marks)

    fun branch(command: BlockMarkCommand): CommandBranch =
        CommandBranch { context, arguments ->
            if (arguments.isNotEmpty()) {
                return@CommandBranch false
            }

            val permission = command.permission.node
            authorizer.authorize(context, permission, BlockMarkMessages.denied(permission)) {
                val target = (context as BlockCommandContext).findBlockTarget()
                context.reply(response(command, target))
            }
            true
        }

    private fun response(
        command: BlockMarkCommand,
        target: BlockCommandTarget,
    ): Message =
        when (target) {
            BlockCommandTarget.NoPlayer -> BlockMarkMessages.noPlayer()
            BlockCommandTarget.NoBlock -> BlockMarkMessages.noBlock()
            is BlockCommandTarget.Found -> handleTarget(command, target)
        }

    private fun handleTarget(
        command: BlockMarkCommand,
        target: BlockCommandTarget.Found,
    ): Message {
        if (pendingBlocks.contains(target.position)) {
            return BlockMarkMessages.pending(target)
        }

        val rules = settings.current.worlds.resolve(target.worldName)
        val current = inspectBlockMark(target.position, target.materialKey)

        return if (command == BlockMarkCommand.INSPECT) {
            BlockMarkMessages.inspection(target, rules.markedBlockBreak, current)
        } else {
            try {
                editTarget(command, target, rules, current)
            } catch (_: BlockMarkConflictException) {
                BlockMarkMessages.editConflict(target)
            } catch (failure: BlockMarkUnavailableException) {
                failures.report(logger, "edit mark at ${target.position}", failure)
                BlockMarkMessages.editUnavailable(target)
            }
        }
    }

    private fun editTarget(
        command: BlockMarkCommand,
        target: BlockCommandTarget.Found,
        rules: BlockRules,
        current: BlockMarkReadResult,
    ): Message {
        val expectedMark =
            when (current) {
                is BlockMarkReadResult.Marked -> BlockMarks.Expected.Present(current.mark)
                is BlockMarkReadResult.MaterialMismatch -> BlockMarks.Expected.Present(current.mark)
                BlockMarkReadResult.Unmarked -> BlockMarks.Expected.Absent
                BlockMarkReadResult.Unavailable -> return BlockMarkMessages.editUnavailable(target)
            }
        val settingMark = command == BlockMarkCommand.MARK
        val result =
            when {
                settingMark -> {
                    SetBlockMark(marks, rules)(target.position, target.materialKey, target.actor, expectedMark)
                }

                current is BlockMarkReadResult.MaterialMismatch && isUnsupportedOre(target, rules) -> {
                    BlockMarkEditResult.StaleUnsupportedOre
                }

                else -> {
                    clearBlockMark(target.position, target.materialKey, expectedMark)
                }
            }

        if (result is BlockMarkEditResult.Changed) {
            logEdit(target, result)
        }

        return BlockMarkMessages.edit(target, settingMark, result)
    }

    private fun isUnsupportedOre(
        target: BlockCommandTarget.Found,
        rules: BlockRules,
    ): Boolean {
        val material = target.materialKey
        return target.isOre && rules.evaluateCreativeMaterial(material) is CreativeMaterialEligibility.Denied
    }

    private fun logEdit(
        target: BlockCommandTarget.Found,
        change: BlockMarkEditResult.Changed,
    ) {
        logger.info {
            "Block mark edited by ${target.actorName} (${target.actor.playerId}) in world " +
                "${target.worldName} at ${target.position} (${target.materialKey}): ${change.before} -> ${change.after}"
        }
    }
}
