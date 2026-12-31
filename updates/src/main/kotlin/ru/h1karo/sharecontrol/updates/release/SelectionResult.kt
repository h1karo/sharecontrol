// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

sealed interface SelectionResult {
    data class Update(
        val version: String,
        val artifact: Artifact,
    ) : SelectionResult

    data class Current(
        val version: String,
    ) : SelectionResult

    data object NoCompatibleBuild : SelectionResult

    data class Unavailable(
        val reason: String,
    ) : SelectionResult
}
