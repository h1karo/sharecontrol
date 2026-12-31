// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.transfer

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
}
