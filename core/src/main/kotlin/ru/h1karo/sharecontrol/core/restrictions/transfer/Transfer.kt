// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.transfer

/** Authorization for one operation across the entire participating inventory, including bottom slots. */
data class Transfer(
    val scope: Scope,
    val operation: Operation,
) {
    val isViewingStorage: Boolean
        get() = operation == Operation.OPEN && scope == Scope.CONTAINER

    val required: Set<TransferGrant>
        get() =
            setOfNotNull(
                scope.grant,
                when (operation) {
                    Operation.DROP -> TransferGrant.DROP
                    Operation.PICKUP -> TransferGrant.PICKUP
                    else -> null
                },
            )

    enum class Scope(
        val grant: TransferGrant? = null,
    ) {
        PERSONAL,
        CONTAINER(TransferGrant.CONTAINER),
        MERCHANT(TransferGrant.TRADE),
        PLAYER(TransferGrant.TRANSFER),
        EQUIPMENT(TransferGrant.EQUIPMENT),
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
}
