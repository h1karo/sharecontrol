// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.lifecycle

/** Attempts every release and preserves the first failure, including a failed start. */
internal class Cleanup(
    private var failure: Throwable? = null,
) {
    @Suppress("TooGenericExceptionCaught")
    fun attempt(release: () -> Unit) {
        try {
            release()
        } catch (problem: Throwable) {
            val first = failure
            if (first == null) {
                failure = problem
            } else if (first !== problem) {
                first.addSuppressed(problem)
            }
        }
    }

    fun finish() {
        failure?.let { throw it }
    }
}
