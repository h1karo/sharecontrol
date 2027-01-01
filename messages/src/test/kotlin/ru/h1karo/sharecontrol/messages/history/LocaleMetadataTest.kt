// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import ru.h1karo.sharecontrol.messages.ReferenceTemplate

internal class LocaleMetadataTest {
    private val template = ReferenceTemplate("Hello", emptySet())
    private val reference = ReferenceSnapshot(mapOf("intro" to template))

    @Test
    fun savedV1ReferenceKeepsItsIdentityAndExactEncoding() {
        val bytes = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        val decoded = LocaleHistoryCodec.decode(bytes)

        assertEquals(template, decoded.current.templates["base.one"])
        assertEquals("World", decoded.current.templates["base.two"]?.text)
        assertArrayEquals(bytes, LocaleHistoryCodec.encode(decoded).toByteArray())
    }

    @Test
    fun rejectsPartialReferenceRecordsEvenWhenCurrentIdentityMatches() {
        val saved = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        val missingIdentity = "previous.text.old=Hello\nprevious.parameters.old=\n"
        assertThrows(IllegalArgumentException::class.java) {
            LocaleHistoryCodec.decode(saved + missingIdentity.toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocaleHistoryCodec.decode(saved + "review.parameters.orphan=name\n".toByteArray())
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["approval..base.one", "approval.es", "approval.es.", "approval."])
    fun incompleteApprovalIdsCannotBeReadAsValidHistory(property: String) {
        val saved = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        val fingerprint = "a".repeat(64)
        assertThrows(IllegalArgumentException::class.java) {
            LocaleHistoryCodec.decode(saved + "$property=$fingerprint\n".toByteArray())
        }
    }

    @Test
    fun reviewAndEncodingKeepTheCapturedOrderAndValues() {
        val review = linkedMapOf("z" to template, "a" to template)
        val removed = linkedMapOf("old" to template, "gone" to template)
        val approvals = linkedMapOf("es.last" to "a".repeat(64), "es.first" to "b".repeat(64))
        val previous = ReferenceSnapshot(review + removed)
        val current = ReferenceSnapshot(review.mapValues { ReferenceTemplate("Revised", emptySet()) })
        val history = LocaleMetadata(current, previous, reviewFrom = review, removed = removed, approvals = approvals)
        val expected = history.copy()
        val encoded = LocaleHistoryCodec.encode(history)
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
        assertEquals(encoded, LocaleHistoryCodec.encode(history))
    }

    @Test
    fun updatingApprovalsKeepsBothEncodedHistoriesStable() {
        val original = LocaleMetadata(reference, approvals = mapOf("es.old" to "a".repeat(64)))
        val before = LocaleHistoryCodec.encode(original)
        val replacements = linkedMapOf("es.new" to "b".repeat(64), "es.other" to "c".repeat(64))
        val updated = original.copy(approvals = replacements)
        val after = LocaleHistoryCodec.encode(updated)

        replacements.clear()
        attemptClear(updated.approvals)

        assertEquals(listOf("new", "other"), updated.reviewKeys("es").toList())
        assertEquals(after, LocaleHistoryCodec.encode(updated))
        assertEquals(setOf("old"), original.reviewKeys("es"))
        assertEquals(before, LocaleHistoryCodec.encode(original))
    }

    private fun attemptClear(values: Map<String, *>) {
        try {
            (values as? MutableMap)?.clear()
        } catch (_: UnsupportedOperationException) {
            // An immutable view may reject the write.
        }
    }
}
