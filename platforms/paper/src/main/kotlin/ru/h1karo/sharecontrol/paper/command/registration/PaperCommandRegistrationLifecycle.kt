// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

import com.google.inject.Inject
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.command.PaperCommands
import ru.h1karo.sharecontrol.paper.command.PaperReplySession
import ru.h1karo.sharecontrol.paper.command.PaperRootCommand
import ru.h1karo.sharecontrol.paper.lifecycle.PaperStartup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class PaperCommandRegistrationLifecycle(
    private val rootCommand: PaperCommands,
    private val startup: PaperStartup,
    private val subscribe: (Publication) -> Unit,
) : LifecycleComponent {
    @Inject
    constructor(
        plugin: JavaPlugin,
        rootCommand: PaperCommands,
        access: PaperAccess,
        messages: MessageService,
        startup: PaperStartup,
    ) : this(rootCommand, startup, { publication ->
        val command = PaperRootCommand(plugin, rootCommand, access, messages, publication::isCurrent)
        plugin.lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            publication.publish { name, aliases ->
                event.registrar().register(name, "ShareControl commands", aliases, command)
            }
        }
    })

    private val replySession = PaperReplySession()

    @Suppress("TooGenericExceptionCaught")
    override fun start() {
        if (rootCommand.branchNames.isEmpty()) {
            startup.skipCommandPublication()
            return
        }

        val sessionId = replySession.begin()
        try {
            subscribe(Publication(sessionId))
        } catch (failure: Throwable) {
            stop()
            throw failure
        }
    }

    override fun stop() = replySession.invalidate()

    inner class Publication(
        private val sessionId: Long,
    ) {
        fun isCurrent(): Boolean = replySession.isCurrent(sessionId)

        fun publish(register: (String, List<String>) -> Set<String>) {
            startup.publish(::isCurrent) {
                val labels = register("sc", listOf("sharecontrol"))
                check(labels.isNotEmpty()) { "Paper did not register the ShareControl command" }
            }
        }
    }
}
