// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.ReferenceTemplate

internal class ReferenceSnapshotTest {
    @Test
    fun historyKeepsTheCapturedEntriesAndOrderForItsEntireIdentity() {
        val template = ReferenceTemplate("Hello", emptySet())
        val source = linkedMapOf("z" to template, "a" to template)
        val snapshot = ReferenceSnapshot(source)
        val expected = ReferenceSnapshot(source.toSortedMap())
        val hash = snapshot.hashCode()
        source.clear()

        try {
            (snapshot.templates as? MutableMap)?.entries?.first()?.setValue(ReferenceTemplate("Changed", emptySet()))
        } catch (_: UnsupportedOperationException) {
            // An immutable view may reject the write.
        }

        assertEquals(listOf("z", "a"), snapshot.templates.keys.toList())
        assertEquals(expected, snapshot)
        assertEquals(hash, snapshot.hashCode())
        assertEquals(expected.identity, snapshot.identity)
    }
}
