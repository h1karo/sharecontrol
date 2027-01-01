// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.lifecycle

import org.bukkit.event.Listener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

internal class ListenerGroupTest {
    @Test
    fun failedRegistrationReleasesPartialHandlersAndFinishesFeatureCleanup() {
        val other = object : Listener {}
        val first = object : Listener {}
        val second = object : Listener {}
        val handlers = mutableSetOf<Listener>(other)
        val registration = IllegalStateException("second registration")
        val removal = IllegalStateException("first removal")
        val events = mutableListOf<String>()
        val group =
            ListenerGroup(
                registration = { listener ->
                    handlers += listener
                    if (listener === second) {
                        throw registration
                    }
                },
                unregister = { listener ->
                    handlers -= listener
                    if (listener === first) {
                        events += "first"
                        throw removal
                    }

                    events += "second"
                },
                beforeDetach = { events += "before" },
                afterDetach = { events += "after" },
            )

        val failure = assertThrows(IllegalStateException::class.java) { group.attach { listOf(first, second) } }

        assertSame(registration, failure)
        assertSame(removal, failure.suppressed.single())
        assertEquals(setOf(other), handlers)
        assertEquals(listOf("before", "first", "second", "after"), events)
    }
}
