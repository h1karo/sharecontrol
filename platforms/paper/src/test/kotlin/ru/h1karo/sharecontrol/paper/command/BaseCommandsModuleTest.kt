// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Injector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.messages.MessageLocaleProvider
import ru.h1karo.sharecontrol.messages.MessagesLifecycle
import ru.h1karo.sharecontrol.messages.MessagesModule
import java.util.Locale

internal class BaseCommandsModuleTest {
    @Test
    fun helpGrantDoesNotAuthorizeVersionAndDenialLeavesVersionUnread() {
        var versionReads = 0
        val injector =
            injector {
                versionReads++
                "3.0.0-dev"
            }
        val root = injector.getInstance(RootCommand::class.java)
        val context = RecordingContext(Locale.forLanguageTag("ru-RU"), BaseCommandsModule.HELP.node)

        assertTrue(root.execute(context, listOf("help")))
        assertTrue(root.execute(context, listOf("version")))

        assertEquals(0, versionReads)
        assertEquals(
            listOf(
                "Команды: /sc help, /sc version, /sc update check.",
                "[ShareControl] У вас нет разрешения на выполнение этой команды.",
            ),
            context.replies,
        )
    }

    @Test
    fun versionGrantDoesNotAuthorizeHelpAndVersionIsLiteral() {
        val root = injector { "<red>3.0.0\u00a7a{version}" }.getInstance(RootCommand::class.java)
        val context = RecordingContext(Locale.CANADA, BaseCommandsModule.VERSION.node)

        assertTrue(root.execute(context, listOf("help")))
        assertTrue(root.execute(context, listOf("version")))
        assertFalse(root.execute(context, listOf("version", "unexpected")))

        assertEquals(
            listOf(
                "[ShareControl] You do not have permission to use this command.",
                "Installed ShareControl version: <red>3.0.0\\u00A7a{version}.",
            ),
            context.replies,
        )
    }

    private fun injector(version: () -> String = { "3.0.0-dev" }): Injector {
        val config =
            object : AbstractModule() {
                override fun configure() {
                    bind(MessageLocaleProvider::class.java).toInstance(MessageLocaleProvider { Locale.ENGLISH })
                }
            }
        val injector = Guice.createInjector(CommandsModule(), MessagesModule(), BaseCommandsModule(version), config)
        injector.getInstance(MessagesLifecycle::class.java).start()
        return injector
    }

    private class RecordingContext(
        override val locale: Locale,
        private val grant: String,
    ) : CommandContext {
        val replies = mutableListOf<String>()

        override fun hasPermission(permission: String): Boolean = permission == grant

        override fun reply(message: String) {
            replies += message
        }
    }
}
