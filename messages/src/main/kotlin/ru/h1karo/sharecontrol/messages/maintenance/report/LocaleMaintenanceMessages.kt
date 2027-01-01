// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance.report

import ru.h1karo.sharecontrol.messages.MessageDomain

object LocaleMaintenanceMessages {
    val domain: MessageDomain =
        MessageDomain(
            "locale",
            LocaleMaintenanceMessages::class.java,
            mapOf(
                "invalid-tag" to setOf("tag"),
                "missing-file" to setOf("path"),
                "file-error" to setOf("path", "reason"),
                "history-gap" to setOf("path"),
                "history-error" to setOf("path", "reason"),
                "current" to setOf("path"),
                "missing" to setOf("path", "key", "english"),
                "new-missing" to setOf("path", "key", "english"),
                "duplicate" to setOf("path", "key"),
                "invalid-entry" to setOf("path", "key", "reason"),
                "unknown" to setOf("path", "key"),
                "removed" to setOf("path", "key", "english"),
                "unknown-history" to setOf("path", "key", "english"),
                "review" to setOf("path", "key", "old", "new", "removed", "added", "value", "command"),
                "local-review" to setOf("path", "key", "english", "value", "command"),
                "awaiting" to setOf("path", "key", "value"),
                "awaiting-changed" to setOf("path", "key", "value", "english"),
                "cannot-approve-todo" to setOf("path", "key"),
                "synced" to setOf("path", "added", "annotated", "cleared"),
                "approved" to setOf("path", "scope", "count", "diagnostics", "awaiting", "command"),
            ),
        )
}
