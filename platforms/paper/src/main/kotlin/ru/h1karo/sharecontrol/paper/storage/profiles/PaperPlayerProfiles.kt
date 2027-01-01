// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles.SaveException
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles.SaveException.Reason
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.paper.diagnostics.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import java.util.UUID

/** Player PDC profile persistence. All access happens on Paper's player event thread. */
@Suppress("TooManyFunctions")
internal class PaperPlayerProfiles
    private constructor(
        private val server: Server,
        private val files: PlayerFiles,
        keys: Keys,
        private val diagnostics: PlayerStorageDiagnostics,
    ) : PlayerProfiles {
        private val profileKey = keys.profile
        private val quarantineKey = keys.quarantine

        internal constructor(
            server: Server,
            files: PlayerFiles,
            profileKey: NamespacedKey,
            quarantineKey: NamespacedKey,
            diagnostics: PlayerStorageDiagnostics,
        ) : this(server, files, Keys(profileKey, quarantineKey), diagnostics)

        @Suppress("TooGenericExceptionCaught")
        override fun read(playerId: UUID): PlayerProfiles.Read {
            val player = server.getPlayer(playerId) ?: return PlayerProfiles.Read.Unavailable

            return try {
                val container = player.persistentDataContainer
                val marker = readBytes(container, quarantineKey)
                if (marker != null) {
                    validateMarker(marker)
                    PlayerProfiles.Read.Quarantined
                } else {
                    val previous = readBytes(container, profileKey)
                    previous?.let { PlayerProfiles.Read.Valid(decodeProfile(it)) } ?: PlayerProfiles.Read.Missing
                }
            } catch (failure: SaveException) {
                when (failure.reason) {
                    Reason.UNSUPPORTED -> PlayerProfiles.Read.Unsupported
                    Reason.CORRUPT -> PlayerProfiles.Read.Corrupt
                    else -> PlayerProfiles.Read.Unavailable
                }
            } catch (failure: RuntimeException) {
                diagnostics.report("read player profiles", playerId, failure)
                PlayerProfiles.Read.Unavailable
            }
        }

        override fun write(
            playerId: UUID,
            record: ProfileRecord,
        ) {
            checkpoint(playerId, "write player profiles") { container ->
                val marker = readBytes(container, quarantineKey)
                if (marker != null) {
                    validateMarker(marker)
                    throw SaveException(Reason.CORRUPT)
                }

                val previous = readBytes(container, profileKey)
                previous?.let(::decodeProfile)
                val attempted =
                    try {
                        PlayerProfileCodec.encode(record)
                    } catch (failure: IllegalArgumentException) {
                        throw SaveException(Reason.CORRUPT, failure)
                    }

                WriteAttempt(profileKey, previous, attempted)
            }
        }

        override fun quarantine(playerId: UUID) {
            checkpoint(playerId, "quarantine player profiles") { container ->
                val previous = readBytes(container, quarantineKey)
                previous?.let(::validateMarker)
                WriteAttempt(quarantineKey, previous, QuarantineMarkerCodec.encode())
            }
        }

        private fun checkpoint(
            playerId: UUID,
            operation: String,
            prepare: (PersistentDataContainer) -> WriteAttempt,
        ) {
            val player =
                withDiagnostics(playerId, operation) { server.getPlayer(playerId) }
                    ?: throw SaveException(Reason.UNAVAILABLE)
            val container = withDiagnostics(playerId, operation) { player.persistentDataContainer }
            val attempt = withDiagnostics(playerId, operation) { prepare(container) }
            withDiagnostics(playerId, "read previous profile bytes") { revalidate(container, attempt) }
            withDiagnostics(playerId, "checkpoint player profiles") { saveBytes(player, container, attempt) }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun <T> withDiagnostics(
            playerId: UUID,
            operation: String,
            action: () -> T,
        ): T =
            try {
                action()
            } catch (failure: RuntimeException) {
                val problem = failure as? SaveException ?: SaveException(Reason.UNAVAILABLE, failure)
                val rollback = problem.suppressed.singleOrNull() as? RuntimeException
                val cause = problem.cause as? Exception ?: rollback
                if (cause != null) {
                    diagnostics.report(operation, playerId, cause, rollback, recovery = "the previous bytes")
                }

                throw problem
            }

        private fun readBytes(
            container: PersistentDataContainer,
            key: NamespacedKey,
        ): ByteArray? {
            if (!container.has(key)) {
                return null
            }

            if (!container.has(key, PersistentDataType.BYTE_ARRAY)) {
                throw SaveException(Reason.CORRUPT)
            }

            return container.get(key, PersistentDataType.BYTE_ARRAY)?.copyOf() ?: throw SaveException(Reason.CORRUPT)
        }

        private fun decodeProfile(bytes: ByteArray): ProfileRecord =
            when (val result = PlayerProfileCodec.decode(bytes)) {
                is PlayerProfileCodec.DecodeResult.Decoded -> result.record
                PlayerProfileCodec.DecodeResult.Malformed -> throw SaveException(Reason.CORRUPT)
                PlayerProfileCodec.DecodeResult.UnsupportedVersion -> throw SaveException(Reason.UNSUPPORTED)
            }

        private fun validateMarker(bytes: ByteArray) {
            when (QuarantineMarkerCodec.decode(bytes)) {
                QuarantineMarkerCodec.Result.VALID -> Unit
                QuarantineMarkerCodec.Result.CORRUPT -> throw SaveException(Reason.CORRUPT)
                QuarantineMarkerCodec.Result.UNSUPPORTED -> throw SaveException(Reason.UNSUPPORTED)
            }
        }

        private fun revalidate(
            container: PersistentDataContainer,
            attempt: WriteAttempt,
        ) {
            // Encoding may have run since admission. Never adopt a replacement as the rollback baseline.
            if (attempt.key == profileKey && container.has(quarantineKey)) {
                throw SaveException(Reason.CHANGED)
            }

            val current = readBytes(container, attempt.key)
            if (!current.contentEquals(attempt.previous)) {
                throw SaveException(Reason.CHANGED)
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun saveBytes(
            player: Player,
            container: PersistentDataContainer,
            attempt: WriteAttempt,
        ) {
            if (attempt.key == quarantineKey && attempt.previous != null) {
                saveAndConfirm(player, attempt)
                return
            }

            try {
                container.set(attempt.key, PersistentDataType.BYTE_ARRAY, attempt.bytes.copyOf())
                saveAndConfirm(player, attempt)
            } catch (failure: RuntimeException) {
                val problem = failure as? SaveException ?: SaveException(Reason.UNAVAILABLE, failure)
                restore(container, attempt, problem)
                throw problem
            }
        }

        private fun saveAndConfirm(
            player: Player,
            attempt: WriteAttempt,
        ) {
            // Paper can return normally when saving is disabled or fails.
            player.saveData()
            val snapshot = files.readPrimary(player.uniqueId)
            if (!snapshot.contains(attempt.key, attempt.bytes)) {
                throw SaveException(Reason.UNCONFIRMED, snapshot.failure)
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun restore(
            container: PersistentDataContainer,
            attempt: WriteAttempt,
            failure: SaveException,
        ) {
            try {
                val current = container.get(attempt.key, PersistentDataType.BYTE_ARRAY)
                if (!current.contentEquals(attempt.bytes)) {
                    return
                }

                if (attempt.previous == null) {
                    container.remove(attempt.key)
                } else {
                    container.set(attempt.key, PersistentDataType.BYTE_ARRAY, attempt.previous)
                }
            } catch (rollback: RuntimeException) {
                failure.addSuppressed(rollback)
            }
        }

        private class WriteAttempt(
            val key: NamespacedKey,
            val previous: ByteArray?,
            val bytes: ByteArray,
        )

        private data class Keys(
            val profile: NamespacedKey,
            val quarantine: NamespacedKey,
        )

        companion object {
            @JvmStatic
            fun create(
                plugin: JavaPlugin,
                server: Server,
                files: PlayerFiles,
            ): PaperPlayerProfiles =
                PaperPlayerProfiles(
                    server,
                    files,
                    Keys(NamespacedKey(plugin, "player_profiles"), NamespacedKey(plugin, "profiles_quarantine")),
                    PlayerStorageDiagnostics { plugin.logger },
                )
        }
    }
