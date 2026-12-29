// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles.inventory

/** Encoded item data in the owning platform's item format. */
class ItemData(
    bytes: ByteArray,
) {
    private val data = bytes.copyOf()

    fun bytes(): ByteArray = data.copyOf()

    override fun equals(other: Any?): Boolean = other is ItemData && data.contentEquals(other.data)

    override fun hashCode(): Int = data.contentHashCode()
}
