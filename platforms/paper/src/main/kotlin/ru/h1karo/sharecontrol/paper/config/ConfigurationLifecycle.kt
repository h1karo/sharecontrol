// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger

internal class ConfigurationLifecycle(
    private val file: Path,
    private val saveDefaultConfig: () -> Unit,
    private val reader: WorldPolicyConfigReader,
    private val state: ConfigurationState,
    private val logger: Logger,
) : LifecycleComponent {
    override fun start() {
        val snapshot =
            try {
                saveDefaultConfig()
                reader.read(Files.readString(file))
            } catch (failure: WorldPolicyConfigException) {
                recoverSettings(failure)
            } catch (failure: IOException) {
                recoverSettings(failure)
            }
        state.publish(snapshot)
    }

    override fun stop() = Unit

    private fun recoverSettings(failure: Exception): WorldPolicySnapshot {
        val details = failure.message ?: failure.javaClass.simpleName
        logger.severe(
            "Cannot load config.yml ($details). " +
                "Creative admission is suspended in every world. Fix config.yml and restart.",
        )
        return WorldPolicySnapshot.recovery()
    }
}
