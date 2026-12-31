// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.ReferenceTemplate

internal class LocaleMetadataTest {
    private val template = ReferenceTemplate("Hello", emptySet())
    private val reference = ReferenceSnapshot(mapOf("intro" to template))

    @Test
    fun reviewAndEncodingKeepTheCapturedOrderAndValues() {
        val review = linkedMapOf("z" to template, "a" to template)
        val removed = linkedMapOf("old" to template, "gone" to template)
        val approvals = linkedMapOf("es.last" to "one", "es.first" to "two")
        val history = LocaleMetadata(reference, reviewFrom = review, removed = removed, approvals = approvals)
        val expected = history.copy()
        val encoded = history.encode()
        val hash = history.hashCode()

        review.clear()
        removed.clear()
        approvals.clear()
        attemptClear(history.reviewFrom)
        attemptClear(history.removed)
        attemptClear(history.approvals)

        assertEquals(listOf("z", "a", "last", "first"), history.reviewKeys("es").toList())
        assertEquals(listOf("old", "gone"), history.removed.keys.toList())
        assertEquals(expected, history)
        assertEquals(hash, history.hashCode())
        assertEquals(encoded, history.encode())
    }

    @Test
    fun updatingApprovalsKeepsBothEncodedHistoriesStable() {
        val original = LocaleMetadata(reference, approvals = mapOf("es.old" to "one"))
        val before = original.encode()
        val replacements = linkedMapOf("es.new" to "two", "es.other" to "three")
        val updated = original.copy(approvals = replacements)
        val after = updated.encode()

        replacements.clear()
        attemptClear(updated.approvals)

        assertEquals(listOf("new", "other"), updated.reviewKeys("es").toList())
        assertEquals(after, updated.encode())
        assertEquals(setOf("old"), original.reviewKeys("es"))
        assertEquals(before, original.encode())
    }

    private fun attemptClear(values: Map<String, *>) {
        try {
            (values as? MutableMap)?.clear()
        } catch (_: UnsupportedOperationException) {
            // An immutable view may reject the write.
        }
    }
}
