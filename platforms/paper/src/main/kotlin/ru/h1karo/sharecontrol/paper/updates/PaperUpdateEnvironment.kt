// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.updates

import com.google.inject.Inject
import io.papermc.paper.ServerBuildInfo
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import java.util.NoSuchElementException

internal class PaperUpdateEnvironment
    @Inject
    constructor(
        private val plugin: JavaPlugin,
    ) : UpdateEnvironment {
        override fun findSelectionInput(): SelectionInput? {
            val serverBuildInfo =
                try {
                    ServerBuildInfo.buildInfo()
                } catch (_: NoSuchElementException) {
                    return null
                }

            return findSelectionInputFor(
                serverBuildInfo = serverBuildInfo,
                installedVersion = plugin.pluginMeta.version,
                javaFeature = Runtime.version().feature(),
            )
        }
    }

internal fun findSelectionInputFor(
    serverBuildInfo: ServerBuildInfo?,
    installedVersion: String,
    javaFeature: Int,
): SelectionInput? {
    if (serverBuildInfo == null || serverBuildInfo.brandId() != ServerBuildInfo.BRAND_PAPER_ID) {
        return null
    }

    val paperBuild = serverBuildInfo.buildNumber().orElse(0)
    val minecraftVersion = serverBuildInfo.minecraftVersionId()
    val hasVersions = minecraftVersion.isNotBlank() && installedVersion.isNotBlank()
    return if (hasVersions && paperBuild > 0 && javaFeature > 0) {
        SelectionInput(
            platform = PlatformVersion(type = "paper", version = paperBuild.toString()),
            minecraftVersion = minecraftVersion,
            javaFeature = javaFeature,
            channel = "stable",
            installedVersion = installedVersion,
        )
    } else {
        null
    }
}
