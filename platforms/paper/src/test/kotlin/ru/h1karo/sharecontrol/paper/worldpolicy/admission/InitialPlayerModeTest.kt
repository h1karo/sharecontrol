// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy.admission

import org.bukkit.GameMode
import org.bukkit.Server
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy

internal class InitialPlayerModeTest {
    @Test
    fun usesTheConstructorDefaultEvenWhenTheOverworldModeDiffers() {
        val serverProxy =
            Proxy.newProxyInstance(
                Server::class.java.classLoader,
                arrayOf(Server::class.java, DedicatedServerAccess::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getServer" -> DedicatedServerStub()
                    "getDefaultGameMode" -> GameMode.SURVIVAL
                    else -> error("Unexpected server call: ${method.name}")
                }
            }
        val server = Server::class.java.cast(serverProxy)

        assertEquals(GameMode.CREATIVE, server.readInitialPlayerMode())
    }

    @Test
    fun reportsAnUnavailableConstructorDefault() {
        val serverProxy =
            Proxy.newProxyInstance(
                Server::class.java.classLoader,
                arrayOf(Server::class.java),
            ) { _, method, _ ->
                error("Unexpected server call: ${method.name}")
            }
        val server = Server::class.java.cast(serverProxy)

        assertThrows(IOException::class.java) { server.readInitialPlayerMode() }
    }

    interface DedicatedServerAccess {
        fun getServer(): DedicatedServerStub
    }

    class DedicatedServerStub {
        fun getDefaultGameType(): GameMode = GameMode.CREATIVE
    }
}
