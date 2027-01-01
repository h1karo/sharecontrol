// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage

import org.bukkit.NamespacedKey
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

/** Player PDC names shared by checkpoint, recovery and delivery. */
internal class BedRefundPlayerKeys(
    private val plugin: JavaPlugin,
) {
    fun debit(id: UUID): NamespacedKey = NamespacedKey(plugin, "$DEBIT_PREFIX$id")

    fun due(id: UUID): NamespacedKey = NamespacedKey(plugin, "$DUE_PREFIX$id")

    fun receipt(id: UUID): NamespacedKey = NamespacedKey(plugin, "bed_refund_receipt_$id")

    fun legacy(id: UUID): NamespacedKey = NamespacedKey(plugin, "bed_refund_$id")

    fun debitPrefix(): NamespacedKey = NamespacedKey(plugin, DEBIT_PREFIX)

    fun duePrefix(): NamespacedKey = NamespacedKey(plugin, DUE_PREFIX)

    companion object {
        const val DEBIT_PREFIX = "bed_refund_debit_"
        const val DUE_PREFIX = "bed_refund_due_"
    }
}
