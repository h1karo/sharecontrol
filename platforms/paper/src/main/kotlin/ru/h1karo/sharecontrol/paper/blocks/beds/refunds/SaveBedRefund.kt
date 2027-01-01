// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds

import org.bukkit.entity.Player

/** Server-thread handoff of one placement attempt. A queued rollback may still await delivery. */
internal interface SaveBedRefund {
    /**
     * Accept this rollback or recognize the same outstanding debt.
     * @throws Conflict if a pending debt differs or an existing external rollback cannot be read
     * or matched during publication. Keep the original attempt for retry.
     * @throws PublicationFailure on an unconfirmed write. Retry the identical debt even if a write took effect.
     * The storage owner reports both failures, including final settlement after close.
     */
    @Throws(Conflict::class, PublicationFailure::class)
    fun enqueue(refund: PendingBedRefund)

    /**
     * Attach debit evidence before allowing a later rollback to issue credit.
     * @throws DebitFailure if recording failed. The storage owner has reported the cause.
     */
    @Throws(DebitFailure::class)
    fun record(
        player: Player,
        refund: PendingBedRefund,
    )

    /**
     * Clear the connected owner's debit and due records. For an offline owner, write placement
     * evidence only if the key is absent. Preserve existing bytes even if unreadable or different.
     * Login reconciliation still requires matching evidence before retiring the saved debit.
     */
    fun committed(refund: PendingBedRefund)

    class Conflict(
        cause: RuntimeException? = null,
    ) : RuntimeException("Conflicting bed refund evidence", cause)

    class PublicationFailure(
        cause: RuntimeException,
    ) : RuntimeException("Cannot publish bed refund", cause)

    class DebitFailure(
        cause: RuntimeException,
    ) : RuntimeException("Cannot record bed debit", cause)
}
