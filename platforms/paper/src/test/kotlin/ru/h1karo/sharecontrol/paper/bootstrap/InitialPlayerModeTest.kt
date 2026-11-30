package ru.h1karo.sharecontrol.paper.bootstrap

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
        val server =
            Server::class.java.cast(
                Proxy.newProxyInstance(
                    Server::class.java.classLoader,
                    arrayOf(Server::class.java, DedicatedServerAccess::class.java),
                ) { _, method, _ ->
                    when (method.name) {
                        "getServer" -> DedicatedServerStub()
                        "getDefaultGameMode" -> GameMode.SURVIVAL
                        else -> error("Unexpected server call: ${method.name}")
                    }
                },
            )

        assertEquals(GameMode.CREATIVE, server.readInitialPlayerMode())
    }

    @Test
    fun reportsAnUnavailableConstructorDefault() {
        val server =
            Server::class.java.cast(
                Proxy.newProxyInstance(Server::class.java.classLoader, arrayOf(Server::class.java)) { _, method, _ ->
                    error("Unexpected server call: ${method.name}")
                },
            )

        assertThrows(IOException::class.java) { server.readInitialPlayerMode() }
    }
}

internal interface DedicatedServerAccess {
    fun getServer(): DedicatedServerStub
}

internal class DedicatedServerStub {
    fun getDefaultGameType(): GameMode = GameMode.CREATIVE
}
