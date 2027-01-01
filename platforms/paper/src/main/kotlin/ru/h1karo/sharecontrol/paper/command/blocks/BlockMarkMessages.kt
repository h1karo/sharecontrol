// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException.Reason
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages

internal object BlockMarkMessages {
    private const val DOMAIN = "block-moderation"
    private const val DENIED = "denied"
    private const val NO_PLAYER = "no-player"
    private const val NO_BLOCK = "no-block"
    private const val PENDING = "pending"
    private const val UNMARKED = "unmarked"
    private const val MARKED_PROTECTED = "marked-protected"
    private const val MARKED_DISMANTLE = "marked-dismantle"
    private const val MARK_MISMATCH = "mark-mismatch"
    private const val MARK_UNAVAILABLE = "mark-unavailable"
    private const val EDIT_UNAVAILABLE = "edit-unavailable"
    private const val EDIT_CONFLICT = "edit-conflict"
    private const val EDIT_MULTIPOSITION = "edit-multiposition"
    private const val EDIT_STALE_ORE = "edit-stale-ore"
    private const val SET = "set"
    private const val CLEAR = "clear"
    private const val ALREADY_MARKED = "already-marked"
    private const val ALREADY_UNMARKED = "already-unmarked"

    private val targetArguments = setOf("world", "x", "y", "z", "material")

    val domain =
        MessageDomain(
            name = DOMAIN,
            resourceOwner = BlockMarkMessages::class.java,
            expectedArguments =
                mapOf(
                    DENIED to setOf("permission"),
                    NO_PLAYER to emptySet(),
                    NO_BLOCK to emptySet(),
                    PENDING to targetArguments,
                    UNMARKED to targetArguments,
                    MARKED_PROTECTED to targetArguments + "origin",
                    MARKED_DISMANTLE to targetArguments + "origin",
                    MARK_MISMATCH to targetArguments + setOf("storedMaterial", "origin"),
                    MARK_UNAVAILABLE to targetArguments,
                    EDIT_UNAVAILABLE to targetArguments,
                    EDIT_CONFLICT to targetArguments,
                    EDIT_MULTIPOSITION to targetArguments,
                    EDIT_STALE_ORE to targetArguments,
                    SET to targetArguments,
                    CLEAR to targetArguments,
                    ALREADY_MARKED to targetArguments,
                    ALREADY_UNMARKED to targetArguments,
                ),
        )

    fun denied(permission: String): Message = Message(DOMAIN, DENIED, mapOf("permission" to permission))

    fun noPlayer(): Message = Message(DOMAIN, NO_PLAYER)

    fun noBlock(): Message = Message(DOMAIN, NO_BLOCK)

    fun pending(target: BlockCommandTarget.Found): Message = Message(DOMAIN, PENDING, target.arguments())

    fun inspection(
        target: BlockCommandTarget.Found,
        policy: MarkedBlockBreakPolicy,
        current: BlockMarkReadResult,
    ): Message {
        val arguments = target.arguments()
        return when (current) {
            BlockMarkReadResult.Unmarked -> {
                Message(DOMAIN, UNMARKED, arguments)
            }

            BlockMarkReadResult.Unavailable -> {
                Message(DOMAIN, MARK_UNAVAILABLE, arguments)
            }

            is BlockMarkReadResult.Marked -> {
                val key =
                    when (policy) {
                        MarkedBlockBreakPolicy.PROTECT -> MARKED_PROTECTED
                        MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS -> MARKED_DISMANTLE
                    }
                val origin =
                    current.mark.attribution.playerId
                        .toString()
                Message(DOMAIN, key, arguments + ("origin" to origin))
            }

            is BlockMarkReadResult.MaterialMismatch -> {
                val origin =
                    current.mark.attribution.playerId
                        .toString()
                val stored =
                    mapOf(
                        "storedMaterial" to current.mark.materialKey,
                        "origin" to origin,
                    )
                Message(DOMAIN, MARK_MISMATCH, arguments + stored)
            }
        }
    }

    fun editConflict(
        target: BlockCommandTarget.Found,
        reason: Reason,
    ): Message {
        val key =
            when (reason) {
                Reason.MULTIPLE_POSITIONS -> EDIT_MULTIPOSITION
                Reason.CHANGE_PENDING, Reason.MATERIAL_CHANGED, Reason.MARK_CHANGED -> EDIT_CONFLICT
            }
        return Message(DOMAIN, key, target.arguments())
    }

    fun edit(
        target: BlockCommandTarget.Found,
        outcome: EditTargetMark.Outcome,
    ): Message {
        val key =
            when (outcome) {
                is EditTargetMark.Outcome.Changed -> {
                    when (outcome.edit) {
                        is BlockMarkEdit.Mark -> SET
                        BlockMarkEdit.Clear -> CLEAR
                    }
                }

                EditTargetMark.Outcome.AlreadyMarked -> {
                    ALREADY_MARKED
                }

                EditTargetMark.Outcome.AlreadyUnmarked -> {
                    ALREADY_UNMARKED
                }

                EditTargetMark.Outcome.MultiPosition -> {
                    EDIT_MULTIPOSITION
                }

                EditTargetMark.Outcome.StaleUnsupportedOre -> {
                    EDIT_STALE_ORE
                }

                EditTargetMark.Outcome.Unavailable -> {
                    EDIT_UNAVAILABLE
                }

                is EditTargetMark.Outcome.IneligibleMaterial -> {
                    return RulesMessages
                        .creativeMaterialDenied(outcome.denial, target.materialKey)
                        .copy(cause = Message.Cause.COMMAND_REPLY)
                }
            }
        return Message(DOMAIN, key, target.arguments())
    }

    private fun BlockCommandTarget.Found.arguments(): Map<String, String> =
        mapOf(
            "world" to worldName,
            "x" to position.x.toString(),
            "y" to position.y.toString(),
            "z" to position.z.toString(),
            "material" to materialKey,
        )
}
