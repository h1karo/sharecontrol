// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.transfer

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import java.util.UUID

enum class TransferGrant(
    suffix: String,
) {
    CONTAINER("container"),
    TRADE("trade"),
    TRANSFER("transfer"),
    EQUIPMENT("equipment"),
    DROP("drop"),
    PICKUP("pickup"),
    ;

    val permission =
        ActionPermission("sharecontrol.creative.$suffix", PermissionDefault.NOBODY, setOf(PermissionSender.PLAYER))
}

enum class Endpoint(
    val grant: TransferGrant? = null,
) {
    PERSONAL,
    CONTAINER(TransferGrant.CONTAINER),
    MERCHANT(TransferGrant.TRADE),
    PLAYER(TransferGrant.TRANSFER),
    EQUIPMENT(TransferGrant.EQUIPMENT),
    GROUND,
    UNKNOWN,
}

enum class Operation {
    OPEN,
    CLICK,
    DRAG,
    DROP,
    PICKUP,
    DEATH,
    UNKNOWN,
}

data class Transfer(
    val source: Endpoint,
    val destination: Endpoint,
    val operation: Operation,
) {
    val isViewingStorage: Boolean
        get() = operation == Operation.OPEN && destination == Endpoint.CONTAINER

    val required: Set<TransferGrant>
        get() =
            setOfNotNull(
                source.grant,
                destination.grant,
                when (operation) {
                    Operation.DROP -> TransferGrant.DROP
                    Operation.PICKUP -> TransferGrant.PICKUP
                    else -> null
                },
            )
}

enum class TransferDecision {
    ALLOW,
    DENY,
    SUPPRESS_REWARDS,
}

data class TransferRequest(
    val actor: UUID,
    val profile: ProfileState,
    val admitsCreative: Boolean,
    val transfer: Transfer,
    val permissions: Map<TransferGrant, ActionAccessResult>,
) {
    fun decide(): TransferDecision =
        when {
            profile.pendingOrQuarantined -> TransferDecision.DENY
            profile.activeMode == ProfileMode.SPECTATOR && transfer.isViewingStorage -> TransferDecision.ALLOW
            !profile.usableProfile -> TransferDecision.DENY
            profile.activeMode == ProfileMode.SURVIVAL -> TransferDecision.ALLOW
            profile.activeMode == ProfileMode.ADVENTURE -> TransferDecision.ALLOW
            profile.activeMode != ProfileMode.CREATIVE || !admitsCreative -> TransferDecision.DENY
            else -> decideCreative()
        }

    private fun decideCreative(): TransferDecision =
        when {
            transfer.operation == Operation.DEATH -> TransferDecision.SUPPRESS_REWARDS
            transfer.operation == Operation.UNKNOWN -> TransferDecision.DENY
            transfer.source == Endpoint.UNKNOWN || transfer.destination == Endpoint.UNKNOWN -> TransferDecision.DENY
            transfer.required.all { permissions[it] == ActionAccessResult.Allowed } -> TransferDecision.ALLOW
            else -> TransferDecision.DENY
        }
}
