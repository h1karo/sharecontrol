// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.reservations

/** A rejected reservation never schedules its completion callback. */
internal sealed class ReservationException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {
    class Conflict : ReservationException("Block positions are empty, repeated or already reserved.")

    class TicketFailure(
        val operation: String,
        cause: RuntimeException,
    ) : ReservationException("Cannot $operation.", cause)
}
