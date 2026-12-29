// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.messages.MessageDomain

internal class BlockMarkCommandsModule : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        for (command in BlockMarkCommand.entries) {
            actions.addBinding().toInstance(command.permission)
        }

        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(BlockMarkMessages.domain)
    }

    @ProvidesIntoMap
    @StringMapKey("inspect")
    fun inspect(commands: BlockMarkCommands): CommandBranch = commands.branch(BlockMarkCommand.INSPECT)

    @ProvidesIntoMap
    @StringMapKey("mark")
    fun mark(commands: BlockMarkCommands): CommandBranch = commands.branch(BlockMarkCommand.MARK)

    @ProvidesIntoMap
    @StringMapKey("unmark")
    fun unmark(commands: BlockMarkCommands): CommandBranch = commands.branch(BlockMarkCommand.UNMARK)
}

internal enum class BlockMarkCommand(
    name: String,
) {
    INSPECT("inspect"),
    MARK("mark"),
    UNMARK("unmark"),
    ;

    val permission =
        ActionPermission("sharecontrol.command.$name", PermissionDefault.OPERATORS, PermissionSender.entries.toSet())
}
