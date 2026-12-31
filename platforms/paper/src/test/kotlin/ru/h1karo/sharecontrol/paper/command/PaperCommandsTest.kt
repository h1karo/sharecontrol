// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.messages.Message

internal class PaperCommandsTest {
    @Test
    fun registrationKeepsTheOriginalBranchesAndOrderAfterCallersReuseBothMaps() {
        val calls = mutableListOf<String>()
        val shared =
            mutableMapOf(
                "update" to
                    CommandBranch { _, arguments ->
                        calls += arguments.single()
                        true
                    },
            )
        val paper =
            mutableMapOf(
                "inspect" to PaperBranch { _, _, _ -> calls.add("inspect") },
                "help" to PaperBranch { _, _, _ -> calls.add("help") },
            )
        val root = RootCommand(shared)
        val commands = PaperCommands(root, paper)

        shared.clear()
        paper.clear()

        assertEquals(setOf("update"), root.branchNames)
        assertEquals(listOf("inspect", "help", "update"), commands.branchNames.toList())
        assertTrue(commands.execute(Sender, listOf("HELP")) { error("Unexpected target") })
        assertTrue(commands.execute(Sender, listOf("UPDATE", "check")) { error("Unexpected target") })
        assertEquals(listOf("help", "check"), calls)
    }

    @Test
    fun invalidNamesAndCrossModuleCollisionsFailBeforePublication() {
        val shared = RootCommand(mapOf("update" to CommandBranch { _, _ -> true }))
        val branch = PaperBranch { _, _, _ -> true }
        for (name in listOf("", "up date", "Update", "update")) {
            assertThrows(IllegalArgumentException::class.java) {
                PaperCommands(shared, mapOf(name to branch))
            }
        }
    }

    private object Sender : CommandContext {
        override fun checkPermissionAndReportFailure(permission: String): Boolean = error(permission)

        override fun reply(message: Message): Unit = error(message)
    }
}
