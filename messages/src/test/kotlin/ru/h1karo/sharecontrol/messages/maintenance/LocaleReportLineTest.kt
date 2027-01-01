// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.maintenance.report.LocaleMaintenanceMessages
import ru.h1karo.sharecontrol.messages.maintenance.report.LocaleReportLine
import java.util.Locale

internal class LocaleReportLineTest {
    @Test
    fun originalAndCopyRenderTheirOwnOrderedArgumentsAfterProducerEdits() {
        val domain = LocaleMaintenanceMessages.domain
        val snapshot = MessageCatalogStore(setOf(domain)).loadPackaged(LocaleSettings())
        val service = MessageService { snapshot }
        val arguments = linkedMapOf("path" to "es.properties", "key" to "base.key", "english" to "{value}")
        val original = LocaleReportLine("missing", arguments)
        arguments["path"] = "fr.properties"
        val copy = original.copy(arguments = arguments)
        arguments.clear()

        assertEquals(listOf("path", "key", "english"), original.arguments.keys.toList())
        assertEquals(original.arguments.keys.toList(), copy.arguments.keys.toList())
        assertEquals(original, original.copy())
        val english = Message(domain.name, original.key, original.arguments)
        val russian = Message(domain.name, copy.key, copy.arguments)
        assertEquals(
            "es.properties · base.key is missing. Current English: {value}",
            service.resolve(english, null).plainText(),
        )
        assertEquals(
            "fr.properties · отсутствует base.key. Текущий текст: {value}",
            service.resolve(russian, Locale.forLanguageTag("ru")).plainText(),
        )
    }
}
