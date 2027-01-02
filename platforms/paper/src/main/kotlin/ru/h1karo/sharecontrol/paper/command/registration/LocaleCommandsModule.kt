// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

import com.google.inject.AbstractModule
import com.google.inject.Provider
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.maintenance.LocaleApprovalScope
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenanceException
import ru.h1karo.sharecontrol.messages.maintenance.LocaleResult
import ru.h1karo.sharecontrol.messages.maintenance.report.LocaleMaintenanceMessages
import ru.h1karo.sharecontrol.messages.maintenance.report.lines
import ru.h1karo.sharecontrol.messages.maintenance.report.reportLines
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.command.PaperBranch

internal class LocaleCommandsModule : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        for (operation in Operation.entries) {
            actions.addBinding().toInstance(operation.permission)
        }

        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(LocaleMaintenanceMessages.domain)
    }

    @ProvidesIntoMap
    @StringMapKey("locale")
    fun locale(
        maintenance: Provider<LocaleMaintenance>,
        authorizer: CommandAuthorizer,
    ): PaperBranch =
        PaperBranch { invocation, arguments ->
            val operation = Operation.entries.find { it.name.equals(arguments.firstOrNull(), ignoreCase = true) }
            val request = operation?.parse(arguments) ?: return@PaperBranch false
            val context = invocation.context
            authorizer.authorize(context, operation.permission.node, BaseMessages.denied()) {
                val lines =
                    try {
                        reportLines(request.execute(maintenance.get()))
                    } catch (failure: LocaleMaintenanceException) {
                        failure.lines()
                    }
                for (line in lines) {
                    val message = Message(LocaleMaintenanceMessages.domain.name, line.key, line.arguments)
                    context.reply(message)
                }
            }

            true
        }

    private enum class Operation {
        CHECK,
        SYNC,
        APPROVE,
        ;

        val permission =
            ActionPermission(
                node = "sharecontrol.command.locale-${name.lowercase()}",
                default = PermissionDefault.OPERATORS,
                allowedSenders = PermissionSender.entries.toSet(),
            )

        fun parse(arguments: List<String>): Request? {
            val tag = arguments.getOrNull(1) ?: return null
            return when (this) {
                CHECK -> if (arguments.size == 2) Request.Check(tag) else null
                SYNC -> if (arguments.size == 2) Request.Sync(tag) else null
                APPROVE -> approvalScope(arguments.drop(2))?.let { Request.Approve(tag, it) }
            }
        }

        private fun approvalScope(arguments: List<String>): LocaleApprovalScope? =
            when {
                arguments == listOf("--all") -> LocaleApprovalScope.All
                arguments.size == 2 && arguments.first() == "--domain" -> LocaleApprovalScope.Domain(arguments.last())
                arguments.size == 1 && !arguments.first().startsWith("--") -> LocaleApprovalScope.Key(arguments.first())
                else -> null
            }
    }

    private sealed interface Request {
        fun execute(maintenance: LocaleMaintenance): LocaleResult

        class Check(
            private val tag: String,
        ) : Request {
            override fun execute(maintenance: LocaleMaintenance) = maintenance.check(tag)
        }

        class Sync(
            private val tag: String,
        ) : Request {
            override fun execute(maintenance: LocaleMaintenance) = maintenance.sync(tag)
        }

        class Approve(
            private val tag: String,
            private val scope: LocaleApprovalScope,
        ) : Request {
            override fun execute(maintenance: LocaleMaintenance) = maintenance.approve(tag, scope)
        }
    }
}
