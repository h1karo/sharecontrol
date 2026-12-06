// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.AbstractModule
import com.google.inject.Provider
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.PermissionDefault
import ru.h1karo.sharecontrol.core.access.PermissionSender
import ru.h1karo.sharecontrol.messages.CommandAuthorizer
import ru.h1karo.sharecontrol.messages.LocaleApprovalScope
import ru.h1karo.sharecontrol.messages.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.LocaleMaintenanceMessages
import ru.h1karo.sharecontrol.messages.LocaleReportLine
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService

internal class LocaleCommandsModule : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        for (operation in LocaleOperation.entries) {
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
        messages: MessageService,
        authorizer: CommandAuthorizer,
    ): CommandBranch =
        CommandBranch { context, arguments ->
            val operation = LocaleOperation.entries.find { it.name.equals(arguments.firstOrNull(), ignoreCase = true) }
            val action = operation?.parse(arguments) ?: return@CommandBranch false
            authorizer.authorize(context, operation.permission.node, BaseMessages.denied()) {
                for (line in action(maintenance.get())) {
                    val message = Message(LocaleMaintenanceMessages.domain.name, line.key, line.arguments)
                    context.reply(messages.render(message, context.locale).text)
                }
            }
            true
        }
}

internal enum class LocaleOperation {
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

    fun parse(arguments: List<String>): ((LocaleMaintenance) -> List<LocaleReportLine>)? {
        val tag = arguments.getOrNull(1) ?: return null
        return when (this) {
            CHECK -> {
                if (arguments.size == 2) ({ it.check(tag) }) else null
            }

            SYNC -> {
                if (arguments.size == 2) ({ it.sync(tag) }) else null
            }

            APPROVE -> {
                approvalScope(arguments.drop(2))?.let { scope -> { maintenance -> maintenance.approve(tag, scope) } }
            }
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
