// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

class RootCommand(
    private val branches: Map<String, CommandBranch>,
) {
    val branchNames: Set<String>
        get() = branches.keys

    init {
        for (name in branchNames) {
            require(name.isNotEmpty() && name == name.lowercase() && name.none(Char::isWhitespace)) {
                "Command branch name '$name' must be a non-empty lowercase token without whitespace"
            }
        }
    }

    fun execute(
        context: CommandContext,
        arguments: List<String>,
    ): Boolean {
        val branch = arguments.firstOrNull()?.let { branches[it.lowercase()] }
        return branch?.execute(context, arguments.drop(1)) ?: false
    }
}
