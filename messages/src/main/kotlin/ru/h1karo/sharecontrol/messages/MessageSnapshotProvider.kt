// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

/** Supplies the active catalog at delivery time, including any successful reload. */
fun interface MessageSnapshotProvider {
    fun snapshot(): MessageCatalogSnapshot
}
