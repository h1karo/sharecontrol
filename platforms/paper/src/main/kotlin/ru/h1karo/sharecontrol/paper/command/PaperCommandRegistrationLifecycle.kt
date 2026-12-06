// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.Inject
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.messages.MessageLocaleProvider
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.PaperReplySession
import ru.h1karo.sharecontrol.paper.PaperRootCommand
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class PaperCommandRegistrationLifecycle
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val rootCommand: RootCommand,
        private val access: PaperAccess,
        private val messages: MessageService,
        private val localeProvider: MessageLocaleProvider,
    ) : LifecycleComponent {
        private val replySession = PaperReplySession()

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            if (rootCommand.branchNames.isEmpty()) {
                return
            }

            val sessionId = replySession.begin()
            val command =
                PaperRootCommand(
                    plugin = plugin,
                    rootCommand = rootCommand,
                    access = access,
                    messages = messages,
                    localeProvider = localeProvider,
                    isCurrentSession = { replySession.isCurrent(sessionId) },
                )
            try {
                plugin.registerCommand("sc", "ShareControl commands", listOf("sharecontrol"), command)
            } catch (failure: Throwable) {
                stop()
                throw failure
            }
        }

        override fun stop() = replySession.invalidate()
    }
