// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.Inject
import com.google.inject.Singleton
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.core.blocks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockRules
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMark
import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.SetBlockMark
import ru.h1karo.sharecontrol.messages.CommandAuthorizer
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.blocks.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicySettings
import java.util.logging.Logger

@Singleton
internal class BlockMarkCommands(
    private val marks: BlockMarks,
    private val settings: WorldPolicySettings,
    private val pendingBlocks: PendingBlockLookup,
    private val messages: MessageService,
    private val authorizer: CommandAuthorizer,
    private val logger: Logger,
) {
    @Inject
    constructor(
        marks: BlockMarks,
        settings: WorldPolicySettings,
        pendingBlocks: PendingBlockLookup,
        messages: MessageService,
        authorizer: CommandAuthorizer,
        plugin: JavaPlugin,
    ) : this(marks, settings, pendingBlocks, messages, authorizer, plugin.logger)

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
                context.reply(messages.render(response(command, target), context.locale).text)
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

        val rules = settings.current.resolve(target.worldName)
        val current = inspectBlockMark(target.position, target.materialKey)

        return if (command == BlockMarkCommand.INSPECT) {
            BlockMarkMessages.inspection(target, rules.markedBlockBreak, current)
        } else {
            editTarget(command, target, rules, current)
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
                is BlockMarkReadResult.Marked -> current.mark
                is BlockMarkReadResult.MaterialMismatch -> current.mark
                BlockMarkReadResult.Unmarked -> null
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
