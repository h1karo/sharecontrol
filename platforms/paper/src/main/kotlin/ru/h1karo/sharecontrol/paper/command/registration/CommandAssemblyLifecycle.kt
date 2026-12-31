// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

import com.google.inject.Inject
import com.google.inject.Provider
import ru.h1karo.sharecontrol.paper.command.PaperCommands
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

/** Resolves the combined dispatcher after loading and before feature attachment. */
internal class CommandAssemblyLifecycle
    @Inject
    constructor(
        private val rootCommand: Provider<PaperCommands>,
    ) : LifecycleComponent {
        override fun start() {
            rootCommand.get()
        }

        override fun stop() = Unit
    }
