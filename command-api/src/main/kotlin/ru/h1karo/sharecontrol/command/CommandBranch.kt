// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

fun interface CommandBranch {
    /**
     * Handles a command using the arguments after the branch name.
     * Returns false when the platform should show usage.
     */
    fun execute(
        context: CommandContext,
        arguments: List<String>,
    ): Boolean
}
