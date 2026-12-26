// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.Provider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.messages.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import java.nio.file.Files
import java.nio.file.Path

internal class LocaleCommandsModuleTest {
    @Test
    fun deniesBeforeOpeningMaintenanceAndKeepsOrderedReportValues(
        @TempDir directory: Path,
    ) {
        val file = Files.createDirectory(directory.resolve("locales")).resolve("es.properties")
        Files.writeString(file, "old=extra\n")
        val literal = "&a {other} A§aB"
        val reference = ReferenceTemplate(literal, setOf("other"))
        var requests = 0
        val maintenance =
            Provider {
                requests++
                LocaleMaintenance(directory, mapOf("test.key" to reference))
            }
        val branch = LocaleCommandsModule().locale(maintenance, CommandAuthorizer())
        val denied = Sender(granted = false)
        val commands = listOf(listOf("check", "es"), listOf("sync", "es"), listOf("approve", "es", "--all"))
        for (command in commands) {
            assertTrue(branch.execute(denied, command))
        }

        assertEquals(0, requests)
        assertEquals(List(3) { BaseMessages.denied().copy(cause = MessageCause.PERMISSION_DENIAL) }, denied.replies)

        val allowed = Sender(granted = true)
        assertTrue(branch.execute(allowed, commands.first()))
        assertEquals(1, requests)
        assertEquals(listOf("history-gap", "unknown", "missing"), allowed.replies.map { it.key })
        assertEquals(mapOf("path" to file.toString(), "key" to "old"), allowed.replies[1].arguments)
        assertEquals(
            mapOf("path" to file.toString(), "key" to "test.key", "english" to literal),
            allowed.replies.last().arguments,
        )
    }

    private class Sender(
        private val granted: Boolean,
    ) : CommandContext {
        val replies = mutableListOf<Message>()

        override fun hasPermission(permission: String): Boolean = granted

        override fun reply(message: Message) {
            replies += message
        }
    }
}
