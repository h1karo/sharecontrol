// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config.runtime

import ru.h1karo.sharecontrol.messages.MessageCatalogSnapshot
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationException
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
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
    private val reader = PluginConfigurationReader()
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

    override val current: PluginSettingsSnapshot
        get() = getSnapshot().settings

    override fun snapshot(): MessageCatalogSnapshot = getSnapshot().messages

    fun initialize(saveDefaultConfig: () -> Unit = {}) {
        check(active == null) { "ShareControl configuration was already initialized" }
        val settings =
            try {
                saveDefaultConfig()
                readSettings()
            } catch (failure: PluginConfigurationException) {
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
        publish(Snapshot(settings, messages))
    }

    fun loadCandidate(): Snapshot {
        getSnapshot()
        val settings = readSettings()
        val messages = catalogs.loadInstalled(dataDirectory, settings.locales, exportShipped = false)
        return Snapshot(settings, messages)
    }

    fun prepareUpdates(settings: UpdateSettings): Runnable? = updateObserver?.invoke(settings)

    private fun readSettings(): PluginSettingsSnapshot = reader.read(Files.readString(configFile))

    fun publish(candidate: Snapshot) {
        active = candidate
        for (diagnostic in candidate.messages.diagnostics) {
            logger.warning(diagnostic.toString())
        }
    }

    private fun getSnapshot(): Snapshot = checkNotNull(active) { "ShareControl configuration is unavailable" }

    private fun recoverSettings(failure: Exception): PluginSettingsSnapshot {
        val details = failure.message ?: failure.javaClass.simpleName
        logger.log(
            Level.SEVERE,
            "Cannot load config.yml ($details). Creative admission is suspended in every world. " +
                "Fix config.yml and run /sc reload.",
            failure,
        )
        return PluginSettingsSnapshot.recovery()
    }

    fun reportRejection(detail: String) {
        logger.warning("Cannot reload ShareControl configuration ($detail).")
    }

    data class Snapshot(
        val settings: PluginSettingsSnapshot,
        val messages: MessageCatalogSnapshot,
    )
}
