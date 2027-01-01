// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

import com.google.inject.Provider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenance
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger

internal class LocaleCommandsModuleTest {
    private val unexpectedTarget = { error("Unexpected target lookup") }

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
                LocaleMaintenance(directory, mapOf("test.key" to reference), Logger.getAnonymousLogger())
            }
        val branch = LocaleCommandsModule().locale(maintenance, CommandAuthorizer())
        val denied = Sender(granted = false)
        val commands = listOf(listOf("check", "es"), listOf("sync", "es"), listOf("approve", "es", "--all"))
        for (command in commands) {
            assertTrue(branch.execute(denied, command, unexpectedTarget))
        }

        assertEquals(0, requests)
        assertEquals(List(3) { BaseMessages.denied().copy(cause = Message.Cause.PERMISSION_DENIAL) }, denied.replies)

        val allowed = Sender(granted = true)
        assertTrue(branch.execute(allowed, commands.first(), unexpectedTarget))
        assertEquals(1, requests)
        assertEquals(listOf("history-gap", "unknown", "missing"), allowed.replies.map { it.key })
        assertEquals(mapOf("path" to file.toString(), "key" to "old"), allowed.replies[1].arguments)
        assertEquals(
            mapOf("path" to file.toString(), "key" to "test.key", "english" to literal),
            allowed.replies.last().arguments,
        )
    }

    @Test
    fun rejectsMalformedScopesBeforeDispatchAndPreservesValidScopes(
        @TempDir directory: Path,
    ) {
        val sender = Sender(granted = true)
        val provider = Provider { LocaleMaintenance(directory, emptyMap(), Logger.getAnonymousLogger()) }
        val branch = LocaleCommandsModule().locale(provider, CommandAuthorizer())
        val approve = listOf("APPROVE", "es")
        for (invalid in listOf(emptyList(), listOf("--domain"), listOf("--bad"), listOf("--all", "extra"))) {
            assertFalse(branch.execute(sender, approve + invalid, unexpectedTarget))
        }

        assertFalse(branch.execute(sender, listOf("check", "es", "extra"), unexpectedTarget))
        assertFalse(branch.execute(sender, listOf("sync"), unexpectedTarget))
        assertTrue(sender.replies.isEmpty())

        for (scope in listOf(listOf("base.key"), listOf("--domain", "base"), listOf("--all"))) {
            assertTrue(branch.execute(sender, approve + scope, unexpectedTarget))
            assertEquals("approved", sender.replies.last().key)
            assertEquals(scope.joinToString(" "), sender.replies.last().arguments["scope"])
        }
    }

    @Test
    fun failedHistoryReadKeepsScopedDiagnosticsBeforeErrorAndZeroSummary(
        @TempDir directory: Path,
    ) {
        val file = Files.createDirectory(directory.resolve("locales")).resolve("es.properties")
        Files.write(file, listOf("other.z=Other", "base.z=Last", "base.a=First"))
        val history = Files.createDirectory(directory.resolve("locale-history.properties"))
        val provider = Provider { LocaleMaintenance(directory, emptyMap(), Logger.getAnonymousLogger()) }
        val branch = LocaleCommandsModule().locale(provider, CommandAuthorizer())
        val sender = Sender(granted = true)
        val command = listOf("approve", "es", "--domain", "base")
        assertTrue(branch.execute(sender, command, unexpectedTarget))

        val replies = sender.replies
        assertEquals(listOf("unknown", "unknown", "file-error", "approved"), replies.map { it.key })
        assertEquals(listOf("base.a", "base.z"), replies.mapNotNull { it.arguments["key"] })
        assertEquals(history.toString(), replies[2].arguments["path"])
        assertEquals(
            mapOf(
                "path" to file.toString(),
                "scope" to "--domain base",
                "count" to "0",
                "diagnostics" to "2",
                "awaiting" to "0",
                "command" to "/sc locale check es",
            ),
            replies.last().arguments,
        )
    }

    private class Sender(
        private val granted: Boolean,
    ) : CommandContext {
        val replies = mutableListOf<Message>()

        override fun checkPermissionAndReportFailure(permission: String): Boolean = granted

        override fun reply(message: Message) {
            replies += message
        }
    }
}
