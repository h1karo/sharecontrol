// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

sealed interface SelectionResult {
    /** Only completed outcomes can cross the service boundary or remain in the cache. */
    sealed interface Completed : SelectionResult

    data class Update(
        val version: String,
        val artifact: Artifact,
    ) : Completed

    data class Current(
        val installedVersion: String,
        val compatibleVersion: String,
    ) : Completed

    data object NoCompatibleBuild : Completed

    data object SourceUnavailable : Completed

    class Unavailable(
        val category: Category,
        val cause: Exception,
    ) : SelectionResult {
        enum class Category {
            TRANSPORT,
            INVALID_METADATA,
            UNEXPECTED,
        }
    }
}
