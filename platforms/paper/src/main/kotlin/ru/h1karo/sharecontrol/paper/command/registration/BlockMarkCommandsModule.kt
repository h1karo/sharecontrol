// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import org.bukkit.command.CommandSender
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.ClearBlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.edit.SetBlockMark
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.paper.command.PaperBranch
import ru.h1karo.sharecontrol.paper.command.blocks.BlockCommandTarget
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkCommand
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkCommands
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkMessages
import ru.h1karo.sharecontrol.paper.command.blocks.EditTargetMark
import ru.h1karo.sharecontrol.paper.command.blocks.PaperBlockTarget

internal class BlockMarkCommandsModule(
    private val resolveTarget: (CommandSender) -> BlockCommandTarget = { PaperBlockTarget(it).resolve() },
) : AbstractModule() {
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

    @Provides
    fun provideEdit(marks: BlockMarks): EditTargetMark = EditTargetMark(SetBlockMark(marks), ClearBlockMark(marks))

    @ProvidesIntoMap
    @StringMapKey("inspect")
    fun inspect(commands: BlockMarkCommands): PaperBranch = commands.branch(BlockMarkCommand.INSPECT)

    @ProvidesIntoMap
    @StringMapKey("mark")
    fun mark(commands: BlockMarkCommands): PaperBranch = commands.branch(BlockMarkCommand.MARK)

    @ProvidesIntoMap
    @StringMapKey("unmark")
    fun unmark(commands: BlockMarkCommands): PaperBranch = commands.branch(BlockMarkCommand.UNMARK)

    private fun BlockMarkCommands.branch(command: BlockMarkCommand): PaperBranch =
        PaperBranch { invocation, arguments ->
            execute(command, invocation.context, arguments) { resolveTarget(invocation.sender) }
        }
}
