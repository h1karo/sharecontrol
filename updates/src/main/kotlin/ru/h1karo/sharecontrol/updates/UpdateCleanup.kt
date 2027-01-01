// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

/** Try every release and keep independent failures on the first error, including during startup rollback. */
internal class UpdateCleanup(
    private var failure: Throwable? = null,
) {
    @Suppress("TooGenericExceptionCaught")
    fun attempt(release: () -> Unit) {
        try {
            release()
        } catch (error: Throwable) {
            val primary = failure
            if (primary == null) {
                failure = error
            } else if (primary !== error && primary.suppressed.none { it === error }) {
                primary.addSuppressed(error)
            }
        }
    }

    fun finish() {
        failure?.let { throw it }
    }
}
