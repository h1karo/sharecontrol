// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy

import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialDenialReason
import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.MessageDomain

internal object RulesMessages {
    private const val DOMAIN = "rules"
    private const val UNVERIFIED_MATERIAL = "unverified-material"
    private const val MATERIAL_NOT_CONFIGURED = "material-not-configured"
    private const val PROTECTED_BREAK = "protected-break"
    private const val MARK_UNAVAILABLE = "mark-unavailable"
    private const val CREATIVE_PLACE_PERMISSION_DENIED = "creative-place-permission-denied"

    val domain =
        MessageDomain(
            name = DOMAIN,
            resourceOwner = RulesMessages::class.java,
            expectedArguments =
                mapOf(
                    UNVERIFIED_MATERIAL to setOf("material"),
                    MATERIAL_NOT_CONFIGURED to setOf("material"),
                    PROTECTED_BREAK to emptySet(),
                    MARK_UNAVAILABLE to emptySet(),
                    CREATIVE_PLACE_PERMISSION_DENIED to setOf("permission"),
                ),
        )

    fun creativeMaterialDenied(
        denial: CreativeMaterialEligibility.Denied,
        material: String,
    ): Message {
        val key =
            when (denial.reason) {
                CreativeMaterialDenialReason.UNVERIFIED_MATERIAL -> UNVERIFIED_MATERIAL
                CreativeMaterialDenialReason.NOT_CONFIGURED -> MATERIAL_NOT_CONFIGURED
            }
        return Message(DOMAIN, key, mapOf("material" to material), MessageCause.STANDALONE_NOTICE)
    }

    fun protectedBreak(): Message = Message(DOMAIN, PROTECTED_BREAK, cause = MessageCause.STANDALONE_NOTICE)

    fun markUnavailable(): Message = Message(DOMAIN, MARK_UNAVAILABLE, cause = MessageCause.STANDALONE_NOTICE)

    fun creativePlacePermissionDenied(permission: String): Message =
        Message(
            DOMAIN,
            CREATIVE_PLACE_PERMISSION_DENIED,
            mapOf("permission" to permission),
            MessageCause.STANDALONE_NOTICE,
        )
}
