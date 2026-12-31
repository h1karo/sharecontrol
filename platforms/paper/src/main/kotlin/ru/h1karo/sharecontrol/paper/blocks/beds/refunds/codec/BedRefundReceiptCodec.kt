// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec

import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund

internal object BedRefundReceiptCodec {
    private const val VERSION: Byte = 1
    private const val SIZE = 3
    private const val OFF_HAND = -1
    private const val LAST_STORAGE_SLOT = 35

    fun encode(
        refund: PendingBedRefund,
        slot: Int,
    ): ByteArray {
        require(slot in OFF_HAND..LAST_STORAGE_SLOT)
        return byteArrayOf(VERSION, BedRefundModeCodec.encode(refund.mode).toByte(), slot.toByte())
    }

    fun matches(
        refund: PendingBedRefund,
        receipt: ByteArray,
    ): Boolean {
        if (receipt.size != SIZE || receipt[0] != VERSION) {
            return false
        }

        val mode = BedRefundModeCodec.encode(refund.mode)
        return receipt[1].toInt() == mode && receipt.last().toInt() in OFF_HAND..LAST_STORAGE_SLOT
    }
}
