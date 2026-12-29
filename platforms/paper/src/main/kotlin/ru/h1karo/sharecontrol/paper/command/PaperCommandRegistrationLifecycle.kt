// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.Inject
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.PaperReplySession
import ru.h1karo.sharecontrol.paper.PaperRootCommand
import ru.h1karo.sharecontrol.paper.PaperStartup
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class PaperCommandRegistrationLifecycle(
    private val rootCommand: RootCommand,
    private val startup: PaperStartup,
    private val subscribe: (Publication) -> Unit,
) : LifecycleComponent {
    @Inject
    constructor(
        plugin: JavaPlugin,
        rootCommand: RootCommand,
        access: PaperAccess,
        messages: MessageService,
        startup: PaperStartup,
    ) : this(rootCommand, startup, { publication ->
        val command = PaperRootCommand(plugin, rootCommand, access, messages, publication::isCurrent)
        plugin.lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            publication.publish {
                event.registrar().register("sc", "ShareControl commands", listOf("sharecontrol"), command)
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

        fun publish(register: () -> Set<String>) {
            startup.publish(::isCurrent) {
                val labels = register()
                check(labels.isNotEmpty()) { "Paper did not register the ShareControl command" }
            }
        }
    }
}
