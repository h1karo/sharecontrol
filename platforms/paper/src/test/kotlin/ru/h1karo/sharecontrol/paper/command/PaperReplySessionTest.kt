// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PaperReplySessionTest {
    @Test
    fun startingAnotherSessionSupersedesThePreviousOne() {
        val session = PaperReplySession()
        val first = session.begin()
        assertTrue(session.isCurrent(first))

        val second = session.begin()
        assertFalse(session.isCurrent(first))
        assertTrue(session.isCurrent(second))
    }

    @Test
    fun invalidatedSessionCannotDeliverAfterPluginIsEnabledAgain() {
        val session = PaperReplySession()
        val oldSessionId = session.begin()

        session.invalidate()
        assertFalse(session.isCurrent(oldSessionId))

        val newSessionId = session.begin()

        assertFalse(session.isCurrent(oldSessionId))
        assertTrue(session.isCurrent(newSessionId))
    }
}
