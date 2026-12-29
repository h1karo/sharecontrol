// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.Inject
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.PaperReplySession
import ru.h1karo.sharecontrol.paper.PaperRootCommand
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class PaperCommandRegistrationLifecycle(
    private val rootCommand: RootCommand,
    private val publish: (() -> Boolean) -> Unit,
) : LifecycleComponent {
    @Inject
    constructor(
        plugin: JavaPlugin,
        rootCommand: RootCommand,
        access: PaperAccess,
        messages: MessageService,
    ) : this(rootCommand, { isCurrentSession ->
        val command = PaperRootCommand(plugin, rootCommand, access, messages, isCurrentSession)
        plugin.registerCommand("sc", "ShareControl commands", listOf("sharecontrol"), command)
    })

    private val replySession = PaperReplySession()

    @Suppress("TooGenericExceptionCaught")
    override fun start() {
        if (rootCommand.branchNames.isEmpty()) {
            return
        }

        val sessionId = replySession.begin()
        try {
            publish { replySession.isCurrent(sessionId) }
        } catch (failure: Throwable) {
            stop()
            throw failure
        }
    }

    override fun stop() = replySession.invalidate()
}
