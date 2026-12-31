// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config.runtime

import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class ConfigurationLifecycle(
    private val saveDefaultConfig: () -> Unit,
    private val configuration: PaperConfiguration,
) : LifecycleComponent {
    override fun start() {
        configuration.initialize(saveDefaultConfig)
    }

    override fun stop() = Unit
}
