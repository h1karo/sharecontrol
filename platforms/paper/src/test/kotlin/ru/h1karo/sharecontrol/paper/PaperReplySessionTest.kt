// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PaperReplySessionTest {
    @Test
    fun invalidatedSessionCannotDeliverAfterPluginIsEnabledAgain() {
        val session = PaperReplySession()
        val oldSessionId = session.begin()

        session.invalidate()
        val newSessionId = session.begin()

        assertFalse(session.isCurrent(oldSessionId))
        assertTrue(session.isCurrent(newSessionId))
    }
}
