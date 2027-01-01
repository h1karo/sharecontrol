// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy.admission

import com.destroystokyo.paper.profile.PlayerProfile
import io.papermc.paper.connection.PlayerConfigurationConnection
import io.papermc.paper.connection.PlayerLoginConnection
import io.papermc.paper.event.connection.PlayerConnectionValidateLoginEvent
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.player.AsyncPlayerPreLoginEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.logging.Filter
import java.util.logging.Logger

internal class CreativeAdmissionTest {
    @Test
    fun refusesSavedCreativeDuringConfigurationWithoutWritingPlayerData(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        val path = writePlayerMode(level, session.id, 1)
        val savedData = Files.readAllBytes(path)

        admission(level).onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))

        assertNotNull(session.disconnectMessage)
        assertArrayEquals(savedData, Files.readAllBytes(path))
    }

    @Test
    fun vanillaCanApplyForcedSurvivalToAPlayerWithSavedSpectatorMode(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        writePlayerMode(level, session.id, 3)
        val admission = admission(level)

        admission.onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))

        val change = gameModeChange(GameMode.SURVIVAL, Cause.DEFAULT_GAMEMODE)
        admission.onGameModeChange(change)

        assertNull(session.disconnectMessage)
        assertFalse(change.isCancelled)
    }

    @Test
    fun recoveryDeniesCreativeChangesButAllowsOtherModeChanges(
        @TempDir level: Path,
    ) {
        val admission = admission(level)
        val creative = gameModeChange(GameMode.CREATIVE, Cause.COMMAND)
        val adventure = gameModeChange(GameMode.ADVENTURE, Cause.COMMAND)
        val spectator = gameModeChange(GameMode.SPECTATOR, Cause.HARDCORE_DEATH)

        listOf(creative, adventure, spectator).forEach(admission::onGameModeChange)

        assertTrue(creative.isCancelled)
        assertNotNull(creative.cancelMessage())
        assertFalse(adventure.isCancelled)
        assertFalse(spectator.isCancelled)
    }

    @Test
    fun finalValidationUsesCurrentServerDefaultForFreshPlayers(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        var default = GameMode.SURVIVAL
        val admission = admission(level) { default }

        admission.onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))

        assertNull(session.disconnectMessage)

        default = GameMode.CREATIVE
        val validation = PlayerConnectionValidateLoginEvent(session.connection, null)
        admission.onValidateLogin(validation)

        assertFalse(validation.isAllowed)
        assertNotNull(session.disconnectMessage)
    }

    @Test
    fun acceptsSavedNonCreativeInAServerWithCreativeDefault(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        writePlayerMode(level, session.id, 2)
        val admission = admission(level) { GameMode.CREATIVE }

        admission.onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))
        val validation = PlayerConnectionValidateLoginEvent(session.connection, null)
        admission.onValidateLogin(validation)

        assertNull(session.disconnectMessage)
        assertTrue(validation.isAllowed)
    }

    @Test
    fun unreadableModeDisconnectsWhileConfigurationIsActive(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        writePlayerMode(level, session.id, -1)

        admission(level).onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))

        assertNotNull(session.disconnectMessage)
    }

    @Test
    fun validSettingsLeaveAdmissionAndCreativeModeChangesAlone(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        writePlayerMode(level, session.id, 1)
        val admission =
            CreativeAdmission(
                creativeAdmissionEnabled = { true },
                defaultGameMode = { GameMode.CREATIVE },
                savedMode = SavedPlayerMode(PlayerFiles { level }, false),
                logger = logger,
            )

        val preLogin = session.preLoginEvent()
        admission.onPreLogin(preLogin)
        admission.onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))
        val validation = PlayerConnectionValidateLoginEvent(session.connection, null)
        admission.onValidateLogin(validation)
        val change = gameModeChange(GameMode.CREATIVE, Cause.COMMAND)
        admission.onGameModeChange(change)

        assertNull(session.disconnectMessage)
        assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, preLogin.loginResult)
        assertTrue(validation.isAllowed)
        assertFalse(change.isCancelled)
    }

    @Test
    fun preservesAnExistingLoginDenial(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        val validation = PlayerConnectionValidateLoginEvent(session.connection, Component.text("Server is full"))

        admission(level) { GameMode.CREATIVE }.onValidateLogin(validation)

        assertEquals(Component.text("Server is full"), validation.kickMessage)
        assertEquals(validation.kickMessage, session.disconnectMessage)
    }

    @Test
    fun refusesAConnectionWithoutACompletedSaveCheck(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        val validation = PlayerConnectionValidateLoginEvent(session.connection, null)

        admission(level).onValidateLogin(validation)

        assertFalse(validation.isAllowed)
        assertNotNull(session.disconnectMessage)
    }

    @Test
    fun refusesFreshPlayersWhenTheInitialModeCannotBeRead(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        val admission = admission(level) { throw IOException("Initial mode unavailable") }

        admission.onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))
        val validation = PlayerConnectionValidateLoginEvent(session.connection, null)

        admission.onValidateLogin(validation)

        assertFalse(validation.isAllowed)
        assertNotNull(session.disconnectMessage)
    }

    @Test
    fun refusesAnUnmigratedSurvivalSaveBeforePaperCanMoveIt(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        val offlineId = UUID.nameUUIDFromBytes("OfflinePlayer:Reader".toByteArray())
        val fallback = writePlayerMode(level, offlineId, 0)
        val original = Files.readAllBytes(fallback)
        val admission =
            CreativeAdmission(
                creativeAdmissionEnabled = { false },
                defaultGameMode = { GameMode.SURVIVAL },
                savedMode = SavedPlayerMode(PlayerFiles { level }, true),
                logger = logger,
            )

        val preLogin = session.preLoginEvent()
        admission.onPreLogin(preLogin)

        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, preLogin.loginResult)
        assertEquals(preLogin.kickMessage(), session.disconnectMessage)
        assertArrayEquals(original, Files.readAllBytes(fallback))
    }

    @Test
    fun preservesAnExistingPreLoginDenial(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        writePlayerMode(level, session.id, 1)
        val preLogin = session.preLoginEvent()
        val reason = Component.text("Server is full")
        preLogin.disallow(AsyncPlayerPreLoginEvent.Result.KICK_FULL, reason)

        admission(level).onPreLogin(preLogin)

        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_FULL, preLogin.loginResult)
        assertEquals(reason, preLogin.kickMessage())
        assertEquals(reason, session.disconnectMessage)
    }

    @Test
    fun allowsCanonicalNonCreativeAndNewProfilesAtPreLogin(
        @TempDir level: Path,
    ) {
        val existing = ConfigurationSession()
        val fresh = ConfigurationSession()
        writePlayerMode(level, existing.id, 0)
        val admission = admission(level) { GameMode.CREATIVE }

        for (session in listOf(existing, fresh)) {
            val preLogin = session.preLoginEvent()
            admission.onPreLogin(preLogin)

            assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, preLogin.loginResult)
            assertNull(session.disconnectMessage)
        }
    }

    @Test
    fun failedWarningCannotDelayRefusalOfAnOfflineSave(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        val offlineId = UUID.nameUUIDFromBytes("OfflinePlayer:Reader".toByteArray())
        val fallback = writePlayerMode(level, offlineId, 0)
        val original = Files.readAllBytes(fallback)
        val savedMode = SavedPlayerMode(PlayerFiles { level }, true)
        val admission = CreativeAdmission({ false }, { GameMode.SURVIVAL }, savedMode, logger)
        logger.filter = Filter { error("Broken handler") }
        val preLogin = session.preLoginEvent()

        admission.onPreLogin(preLogin)

        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, preLogin.loginResult)
        assertEquals(preLogin.kickMessage(), session.disconnectMessage)
        assertArrayEquals(original, Files.readAllBytes(fallback))
    }

    @Test
    fun unreadableModeStillDisconnectsBeforeSpawnWhenLoggingFails(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        writePlayerMode(level, session.id, -1)
        val admission = admission(level) { error("Unexpected default lookup") }
        logger.filter = Filter { error("Broken handler") }
        val preLogin = session.preLoginEvent()

        admission.onPreLogin(preLogin)

        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, preLogin.loginResult)
        assertEquals(preLogin.kickMessage(), session.disconnectMessage)
    }

    @Test
    fun unreadableModeStillDisconnectsDuringConfigurationWhenLoggingFails(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        writePlayerMode(level, session.id, -1)
        val admission = admission(level) { error("Unexpected default lookup") }
        logger.filter = Filter { error("Broken handler") }

        admission.onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))

        assertNotNull(session.disconnectMessage)
    }

    @Test
    fun unreadableDefaultStillRefusesTheConnectionWhenLoggingFails(
        @TempDir level: Path,
    ) {
        val session = ConfigurationSession()
        val admission = admission(level) { throw IOException("Initial mode unavailable") }
        logger.filter = Filter { error("Broken handler") }
        admission.onConfigure(AsyncPlayerConnectionConfigureEvent(session.connection))
        val validation = PlayerConnectionValidateLoginEvent(session.connection, null)

        admission.onValidateLogin(validation)

        assertFalse(validation.isAllowed)
        assertEquals(validation.kickMessage, session.disconnectMessage)
    }

    private fun admission(
        level: Path,
        default: () -> GameMode = { GameMode.SURVIVAL },
    ): CreativeAdmission = CreativeAdmission({ false }, default, SavedPlayerMode(PlayerFiles { level }, false), logger)

    private fun gameModeChange(
        mode: GameMode,
        cause: Cause,
    ): PlayerGameModeChangeEvent {
        val player = proxy(Player::class.java) { _, _ -> false }
        return PlayerGameModeChangeEvent(player, mode, cause, null)
    }

    private val logger = Logger.getAnonymousLogger()

    private class ConfigurationSession {
        val id: UUID = UUID.randomUUID()
        var disconnectMessage: Component? = null
            private set

        private val profile =
            proxy(PlayerProfile::class.java) { method, _ ->
                when (method) {
                    "getId" -> id
                    "getName" -> "Reader"
                    else -> error("Unexpected profile call: $method")
                }
            }

        fun preLoginEvent(): AsyncPlayerPreLoginEvent {
            val loginConnection =
                proxy(PlayerLoginConnection::class.java) { method, args ->
                    check(method == "disconnect") { "Unexpected login connection call: $method" }
                    disconnectMessage = args.single() as Component
                    null
                }
            val address = InetAddress.getLoopbackAddress()
            return AsyncPlayerPreLoginEvent(
                "Reader",
                address,
                InetSocketAddress(address, 25565),
                id,
                false,
                profile,
                "localhost",
                loginConnection,
            )
        }

        val connection =
            proxy(PlayerConfigurationConnection::class.java) { method, args ->
                when (method) {
                    "getProfile" -> {
                        profile
                    }

                    "disconnect" -> {
                        disconnectMessage = args.single() as Component
                        null
                    }

                    else -> {
                        error("Unexpected connection call: $method")
                    }
                }
            }
    }
}

private fun <T> proxy(
    type: Class<T>,
    call: (String, Array<out Any?>) -> Any?,
): T {
    val proxyInstance =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === args?.single()
                else -> call(method.name, args ?: emptyArray())
            }
        }

    return type.cast(proxyInstance)
}
