// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import ru.h1karo.sharecontrol.core.blocks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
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

    fun editUnavailable(target: BlockCommandTarget.Found) = Message(DOMAIN, EDIT_UNAVAILABLE, target.arguments())

    fun edit(
        target: BlockCommandTarget.Found,
        mark: Boolean,
        result: BlockMarkEditResult,
    ): Message {
        val key =
            when (result) {
                is BlockMarkEditResult.Changed -> {
                    if (mark) SET else CLEAR
                }

                BlockMarkEditResult.Unchanged -> {
                    if (mark) ALREADY_MARKED else ALREADY_UNMARKED
                }

                BlockMarkEditResult.MaterialChanged, BlockMarkEditResult.RecordChanged -> {
                    EDIT_CONFLICT
                }

                BlockMarkEditResult.Unavailable -> {
                    EDIT_UNAVAILABLE
                }

                BlockMarkEditResult.MultiPosition -> {
                    EDIT_MULTIPOSITION
                }

                BlockMarkEditResult.StaleUnsupportedOre -> {
                    EDIT_STALE_ORE
                }

                is BlockMarkEditResult.IneligibleMaterial -> {
                    val denial = CreativeMaterialEligibility.Denied(result.reason)
                    return RulesMessages
                        .creativeMaterialDenied(denial, target.materialKey)
                        .copy(cause = MessageCause.COMMAND_REPLY)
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
