// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

class RootCommand(
    branches: Map<String, CommandBranch>,
) {
    private val table = CommandTable(branches)
    val branchNames: Set<String>
        get() = table.branchNames

    fun execute(
        context: CommandContext,
        arguments: List<String>,
    ): Boolean {
        val branch = arguments.firstOrNull()?.let(table::findBranch) ?: return false
        return branch.execute(context, arguments.drop(1))
    }
}
