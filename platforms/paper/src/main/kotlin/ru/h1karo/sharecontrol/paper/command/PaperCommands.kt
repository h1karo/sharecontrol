// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.Inject
import com.google.inject.Singleton
import ru.h1karo.sharecontrol.command.CommandTable
import ru.h1karo.sharecontrol.command.RootCommand
import java.util.Collections

/** Combines shared and Paper branches once, before the root is published. */
@Singleton
internal class PaperCommands
    @Inject
    constructor(
        private val shared: RootCommand,
        branches: Map<String, @JvmSuppressWildcards PaperBranch>,
    ) {
        private val paper = CommandTable(branches)
        val branchNames: Set<String> = Collections.unmodifiableSet(paper.branchNames + shared.branchNames)

        init {
            require(branchNames.size == shared.branchNames.size + paper.branchNames.size) {
                "A Paper command shadows a shared command"
            }
        }

        fun execute(
            invocation: PaperBranch.Invocation,
            arguments: List<String>,
        ): Boolean {
            val context = invocation.context
            val branch = arguments.firstOrNull()?.let(paper::findBranch) ?: return shared.execute(context, arguments)
            return branch.execute(invocation, arguments.drop(1))
        }
    }
