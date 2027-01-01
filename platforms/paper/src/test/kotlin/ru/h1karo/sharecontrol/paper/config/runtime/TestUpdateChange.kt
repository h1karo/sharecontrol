// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config.runtime

import ru.h1karo.sharecontrol.updates.PreparedUpdateChange

internal class TestUpdateChange(
    private val activation: () -> Unit,
) : PreparedUpdateChange {
    override fun activate() = activation()

    override fun close() = Unit
}
