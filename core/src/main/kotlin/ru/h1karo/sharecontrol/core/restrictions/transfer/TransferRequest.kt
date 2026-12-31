// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.transfer

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import java.util.Collections
import java.util.Objects

/** One authorization snapshot. Live participant identity and revalidation belong to the adapter. */
class TransferRequest(
    val profile: ProfileState,
    val admitsCreative: Boolean,
    val transfer: Transfer,
    permissions: Map<TransferGrant, ActionAccessResult>,
) {
    val permissions: Map<TransferGrant, ActionAccessResult> = Collections.unmodifiableMap(LinkedHashMap(permissions))

    fun copy(
        profile: ProfileState = this.profile,
        admitsCreative: Boolean = this.admitsCreative,
        transfer: Transfer = this.transfer,
        permissions: Map<TransferGrant, ActionAccessResult> = this.permissions,
    ): TransferRequest = TransferRequest(profile, admitsCreative, transfer, permissions)

    override fun equals(other: Any?): Boolean {
        if (other !is TransferRequest || profile != other.profile || admitsCreative != other.admitsCreative) {
            return false
        }

        return transfer == other.transfer && permissions == other.permissions
    }

    override fun hashCode(): Int = Objects.hash(profile, admitsCreative, transfer, permissions)

    fun decide(): Decision =
        when {
            profile.pendingOrQuarantined -> Decision.DENY
            profile.admittedSpectator && transfer.isViewingStorage -> Decision.ALLOW
            !profile.ready -> Decision.DENY
            profile.activeMode == ProfileMode.SURVIVAL -> Decision.ALLOW
            profile.activeMode == ProfileMode.ADVENTURE -> Decision.ALLOW
            profile.activeMode != ProfileMode.CREATIVE || !admitsCreative -> Decision.DENY
            else -> decideCreative()
        }

    private fun decideCreative(): Decision =
        when {
            transfer.operation == Operation.DEATH -> Decision.SUPPRESS_REWARDS
            transfer.operation == Operation.UNKNOWN -> Decision.DENY
            transfer.source == Endpoint.UNKNOWN || transfer.destination == Endpoint.UNKNOWN -> Decision.DENY
            transfer.required.all { permissions[it] == ActionAccessResult.Allowed } -> Decision.ALLOW
            else -> Decision.DENY
        }

    enum class Decision {
        ALLOW,
        DENY,
        SUPPRESS_REWARDS,
    }
}
