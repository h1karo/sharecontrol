// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.messages.MessageCatalogSnapshot
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.updates.UpdateSettings
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Level
import java.util.logging.Logger

/** Activates one settings and catalog snapshot on the server thread. Readers can use either from any thread. */
internal class PaperConfiguration(
    private val dataDirectory: Path,
    private val logger: Logger,
    private val catalogs: MessageCatalogStore,
) : PluginSettings,
    MessageSnapshotProvider {
    private val reader = WorldPolicyConfigReader()
    private val configFile = dataDirectory.resolve("config.yml")

    private var updateObserver: ((UpdateSettings) -> Runnable)? = null

    fun onUpdates(prepare: (UpdateSettings) -> Runnable): AutoCloseable {
        check(updateObserver == null)
        prepare(current.updates).run()
        updateObserver = prepare
        return AutoCloseable { updateObserver = null }
    }

    @Volatile
    private var active: Snapshot? = null

    override val current: WorldPolicySnapshot
        get() = requireSnapshot().settings

    override fun snapshot(): MessageCatalogSnapshot = requireSnapshot().messages

    fun initialize(saveDefaultConfig: () -> Unit = {}) {
        check(active == null) { "ShareControl configuration was already initialized" }
        val settings =
            try {
                saveDefaultConfig()
                readSettings()
            } catch (failure: WorldPolicyConfigException) {
                recoverSettings(failure)
            } catch (failure: IOException) {
                recoverSettings(failure)
            }

        val messages =
            try {
                catalogs.loadInstalled(dataDirectory, settings.locales, exportShipped = true)
            } catch (failure: IOException) {
                logger.log(Level.WARNING, "Cannot load installed locales. Using packaged catalogs.", failure)
                catalogs.loadPackaged(settings.locales)
            }
        activate(Snapshot(settings, messages))
    }

    fun reload(): ReloadResult =
        try {
            requireSnapshot()
            val settings = readSettings()
            val messages = catalogs.loadInstalled(dataDirectory, settings.locales, exportShipped = false)
            val activateUpdates = updateObserver?.invoke(settings.updates)

            activate(Snapshot(settings, messages))
            activateUpdates?.run()
            ReloadResult.Applied(messages.diagnostics.size)
        } catch (failure: UpdateScheduleException) {
            reject(failure)
        } catch (failure: WorldPolicyConfigException) {
            reject(failure)
        } catch (failure: IOException) {
            reject(failure)
        }

    private fun readSettings(): WorldPolicySnapshot = reader.read(Files.readString(configFile))

    private fun activate(candidate: Snapshot) {
        active = candidate
        for (diagnostic in candidate.messages.diagnostics) {
            logger.warning(diagnostic.toString())
        }
    }

    private fun requireSnapshot(): Snapshot = checkNotNull(active) { "ShareControl configuration is unavailable" }

    private fun recoverSettings(failure: Exception): WorldPolicySnapshot {
        val details = failure.message ?: failure.javaClass.simpleName
        logger.log(
            Level.SEVERE,
            "Cannot load config.yml ($details). Creative admission is suspended in every world. " +
                "Fix config.yml and run /sc reload.",
            failure,
        )
        return WorldPolicySnapshot.recovery()
    }

    private fun reject(failure: Exception): ReloadResult.Rejected {
        val detail = failure.message ?: failure.javaClass.simpleName
        logger.warning("Cannot reload ShareControl configuration ($detail).")
        return ReloadResult.Rejected(detail)
    }

    private data class Snapshot(
        val settings: WorldPolicySnapshot,
        val messages: MessageCatalogSnapshot,
    )
}

internal sealed interface ReloadResult {
    data class Applied(
        val warnings: Int,
    ) : ReloadResult

    data class Rejected(
        val detail: String,
    ) : ReloadResult
}

internal fun interface ConfigurationReloadListener {
    fun onConfigurationReload()
}

internal class UpdateScheduleException(
    cause: RuntimeException,
) : IllegalStateException("Cannot schedule update checks: ${cause.message}", cause)
