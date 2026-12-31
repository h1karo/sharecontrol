// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import com.google.inject.Inject
import com.google.inject.Singleton
import com.google.inject.name.Named
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import java.util.logging.Logger

@Singleton
internal class BlockMarkCommands
    @Inject
    constructor(
        marks: BlockMarks,
        private val settings: PluginSettings,
        private val pendingBlocks: PendingBlockLookup,
        private val authorizer: CommandAuthorizer,
        @Named("sharecontrol.commands") private val logger: Logger,
    ) {
        private val failures = MarkStorageDiagnostics()
        private val inspectBlockMark = InspectBlockMark(marks)
        private val editTargetMark = EditTargetMark(marks)

        fun execute(
            command: BlockMarkCommand,
            context: CommandContext,
            arguments: List<String>,
            resolveTarget: () -> BlockCommandTarget,
        ): Boolean {
            if (arguments.isNotEmpty()) {
                return false
            }

            val permission = command.permission.node
            authorizer.authorize(context, permission, BlockMarkMessages.denied(permission)) {
                val target = resolveTarget()
                context.reply(response(command, target))
            }

            return true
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

            return when (command) {
                BlockMarkCommand.INSPECT -> BlockMarkMessages.inspection(target, rules.markedBlockBreak, current)
                BlockMarkCommand.MARK -> editTarget(BlockMarkEdit.Mark(target.actor), target, rules, current)
                BlockMarkCommand.UNMARK -> editTarget(BlockMarkEdit.Clear, target, rules, current)
            }
        }

        private fun editTarget(
            edit: BlockMarkEdit,
            target: BlockCommandTarget.Found,
            rules: BlockRules,
            current: BlockMarkReadResult,
        ): Message =
            try {
                when (val outcome = editTargetMark(edit, target, rules, current)) {
                    EditTargetMark.Outcome.Unavailable -> {
                        BlockMarkMessages.editUnavailable(target)
                    }

                    is EditTargetMark.Outcome.Evaluated -> {
                        val result = outcome.result
                        if (result is BlockMarkEditResult.Changed) {
                            logEdit(target, result)
                        }

                        BlockMarkMessages.edit(target, edit is BlockMarkEdit.Mark, result)
                    }
                }
            } catch (_: BlockMarkConflictException) {
                BlockMarkMessages.editConflict(target)
            } catch (failure: BlockMarkUnavailableException) {
                failures.report(logger, "edit mark at ${target.position}", failure)
                BlockMarkMessages.editUnavailable(target)
            }

        private fun logEdit(
            target: BlockCommandTarget.Found,
            change: BlockMarkEditResult.Changed,
        ) {
            logger.info {
                "Block mark edited by ${target.actorName} (${target.actor.playerId}) in world " +
                    "${target.worldName} at ${target.position} (${target.materialKey}): " +
                    "${change.before} -> ${change.after}"
            }
        }
    }
