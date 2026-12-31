// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.diagnostics

import java.security.MessageDigest
import java.util.IdentityHashMap

/** Compare causes and ordered recovery failures without retaining exceptions or their messages. */
@Suppress("TooGenericExceptionCaught")
internal fun failureFingerprint(failure: Throwable): String =
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val ids = IdentityHashMap<Throwable, Int>()
        val pending = ArrayDeque<Throwable>()

        fun index(problem: Throwable): Int =
            ids.getOrPut(problem) {
                pending.addLast(problem)
                ids.size
            }

        index(failure)
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            val detail = current.message
            val frame = current.stackTrace.firstOrNull()
            val cause = current.cause?.let(::index)
            val recovery = current.suppressed.map(::index)
            val site = "$cause:$recovery:${current.javaClass.name}:$frame:${detail?.length}:$detail"
            digest.update(site.toByteArray())
        }

        digest.digest().toHexString()
    } catch (_: RuntimeException) {
        // A provider exception may itself fail while describing the error.
        failure.javaClass.name
    }
