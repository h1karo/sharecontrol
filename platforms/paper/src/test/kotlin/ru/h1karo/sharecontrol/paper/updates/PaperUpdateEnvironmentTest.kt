// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.updates

import io.papermc.paper.ServerBuildInfo
import net.kyori.adventure.key.Key
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.paper.selectionInputFor
import ru.h1karo.sharecontrol.updates.PlatformVersion
import ru.h1karo.sharecontrol.updates.SelectionInput
import java.lang.reflect.Proxy
import java.util.OptionalInt

internal class PaperUpdateEnvironmentTest {
    @Test
    fun mapsTheRunningPaperBuildToReleaseSelectionInput() {
        val input =
            selectionInputFor(
                serverBuildInfo = buildInfo(buildNumber = OptionalInt.of(273)),
                installedVersion = "3.0.0-dev",
                javaFeature = 25,
            )

        assertEquals(
            SelectionInput(
                platform = PlatformVersion(type = "paper", version = "273"),
                minecraftVersion = "26.3",
                javaFeature = 25,
                channel = "stable",
                installedVersion = "3.0.0-dev",
            ),
            input,
        )
    }

    @Test
    fun declinesToBuildSelectionInputForUnknownOrUnsupportedServerBuilds() {
        assertNull(selectionInputFor(null, "3.0.0-dev", 25))
        assertNull(selectionInputFor(buildInfo(buildNumber = OptionalInt.empty()), "3.0.0-dev", 25))
        assertNull(selectionInputFor(buildInfo(brand = Key.key("example:fork")), "3.0.0-dev", 25))
    }

    @Test
    fun declinesToBuildSelectionInputWhenRequiredFactsAreInvalid() {
        val buildInfo = buildInfo()

        assertNull(selectionInputFor(buildInfo, " ", 25))
        assertNull(selectionInputFor(buildInfo, "3.0.0-dev", 0))
    }

    private fun buildInfo(
        brand: Key = ServerBuildInfo.BRAND_PAPER_ID,
        buildNumber: OptionalInt = OptionalInt.of(273),
    ): ServerBuildInfo =
        Proxy.newProxyInstance(
            ServerBuildInfo::class.java.classLoader,
            arrayOf(ServerBuildInfo::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "brandId" -> brand
                "buildNumber" -> buildNumber
                "minecraftVersionId" -> "26.3"
                else -> error("Unexpected ServerBuildInfo call: ${method.name}")
            }
        } as ServerBuildInfo
}
