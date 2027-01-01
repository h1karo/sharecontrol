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
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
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
                when (readQuarantineMarker(container)) {
                    MarkerRead.Quarantined -> PlayerProfiles.Read.Quarantined
                    MarkerRead.Corrupt -> PlayerProfiles.Read.Corrupt
                    MarkerRead.Unsupported -> PlayerProfiles.Read.Unsupported
                    MarkerRead.Missing -> readProfileRecord(container)
                }
            } catch (failure: RuntimeException) {
                diagnostics.report("read player profiles", playerId, failure)
                PlayerProfiles.Read.Unavailable
            }
        }

        @Suppress("TooGenericExceptionCaught")
        override fun write(
            playerId: UUID,
            record: ProfileRecord,
        ): PlayerProfiles.Write {
            return try {
                val player = server.getPlayer(playerId) ?: return PlayerProfiles.Write.UNAVAILABLE
                val container = player.persistentDataContainer
                findWriteRefusal(container) ?: encodeAndWrite(player, container, record)
            } catch (failure: RuntimeException) {
                diagnostics.report("write player profiles", playerId, failure)
                PlayerProfiles.Write.UNAVAILABLE
            }
        }

        private fun findWriteRefusal(container: PersistentDataContainer): PlayerProfiles.Write? =
            when (readQuarantineMarker(container)) {
                MarkerRead.Quarantined, MarkerRead.Corrupt -> PlayerProfiles.Write.CORRUPT
                MarkerRead.Unsupported -> PlayerProfiles.Write.UNSUPPORTED
                MarkerRead.Missing -> findRecordRefusal(readProfileRecord(container))
            }

        private fun findRecordRefusal(current: PlayerProfiles.Read): PlayerProfiles.Write? =
            when (current) {
                PlayerProfiles.Read.Missing, is PlayerProfiles.Read.Valid -> null
                PlayerProfiles.Read.Unavailable -> PlayerProfiles.Write.UNAVAILABLE
                PlayerProfiles.Read.Corrupt, PlayerProfiles.Read.Quarantined -> PlayerProfiles.Write.CORRUPT
                PlayerProfiles.Read.Unsupported -> PlayerProfiles.Write.UNSUPPORTED
            }

        @Suppress("TooGenericExceptionCaught")
        override fun quarantine(playerId: UUID): PlayerProfiles.Write =
            try {
                val player = server.getPlayer(playerId)
                if (player == null) {
                    PlayerProfiles.Write.UNAVAILABLE
                } else {
                    val container = player.persistentDataContainer
                    when (readQuarantineMarker(container)) {
                        MarkerRead.Quarantined -> {
                            saveAndConfirm(player, quarantineKey, QUARANTINE_MARKER).toWriteResult()
                        }

                        MarkerRead.Corrupt -> {
                            PlayerProfiles.Write.CORRUPT
                        }

                        MarkerRead.Unsupported -> {
                            PlayerProfiles.Write.UNSUPPORTED
                        }

                        MarkerRead.Missing -> {
                            writeBytes(player, container, quarantineKey, QUARANTINE_MARKER)
                        }
                    }
                }
            } catch (failure: RuntimeException) {
                diagnostics.report("quarantine player profiles", playerId, failure)
                PlayerProfiles.Write.UNAVAILABLE
            }

        private fun encodeAndWrite(
            player: Player,
            container: PersistentDataContainer,
            record: ProfileRecord,
        ): PlayerProfiles.Write =
            try {
                val encoded = PlayerProfileCodec.encode(record)
                writeBytes(player, container, profileKey, encoded)
            } catch (_: IllegalArgumentException) {
                PlayerProfiles.Write.CORRUPT
            }

        private fun readProfileRecord(container: PersistentDataContainer): PlayerProfiles.Read =
            when {
                !container.has(profileKey) -> {
                    PlayerProfiles.Read.Missing
                }

                !container.has(profileKey, PersistentDataType.BYTE_ARRAY) -> {
                    PlayerProfiles.Read.Corrupt
                }

                else -> {
                    val encoded = container.get(profileKey, PersistentDataType.BYTE_ARRAY)
                    when (val decoded = encoded?.let(PlayerProfileCodec::decode)) {
                        is PlayerProfileCodec.DecodeResult.Decoded -> {
                            PlayerProfiles.Read.Valid(decoded.record)
                        }

                        PlayerProfileCodec.DecodeResult.Malformed,
                        null,
                        -> {
                            PlayerProfiles.Read.Corrupt
                        }

                        PlayerProfileCodec.DecodeResult.UnsupportedVersion -> {
                            PlayerProfiles.Read.Unsupported
                        }
                    }
                }
            }

        private fun readQuarantineMarker(container: PersistentDataContainer): MarkerRead =
            when {
                !container.has(quarantineKey) -> {
                    MarkerRead.Missing
                }

                !container.has(quarantineKey, PersistentDataType.BYTE_ARRAY) -> {
                    MarkerRead.Corrupt
                }

                else -> {
                    val encoded = container.get(quarantineKey, PersistentDataType.BYTE_ARRAY)
                    encoded?.let(::decodeQuarantineMarker) ?: MarkerRead.Corrupt
                }
            }

        private fun writeBytes(
            player: Player,
            container: PersistentDataContainer,
            key: NamespacedKey,
            attempted: ByteArray,
        ): PlayerProfiles.Write =
            when (val previous = readPrevious(container, key)) {
                is PreviousRead.Unavailable -> {
                    diagnostics.report("read previous profile bytes", player.uniqueId, previous.failure)
                    PlayerProfiles.Write.UNAVAILABLE
                }

                PreviousRead.Corrupt -> {
                    PlayerProfiles.Write.CORRUPT
                }

                is PreviousRead.Available -> {
                    saveBytes(player, container, key, attempted, previous.value)
                }
            }

        @Suppress("TooGenericExceptionCaught")
        private fun readPrevious(
            container: PersistentDataContainer,
            key: NamespacedKey,
        ): PreviousRead =
            try {
                val present = container.has(key)
                val bytes = container.get(key, PersistentDataType.BYTE_ARRAY)
                when {
                    present && bytes == null -> {
                        PreviousRead.Corrupt
                    }

                    !present && bytes != null -> {
                        PreviousRead.Corrupt
                    }

                    else -> {
                        PreviousRead.Available(PreviousBytes(present, bytes?.copyOf()))
                    }
                }
            } catch (failure: RuntimeException) {
                PreviousRead.Unavailable(failure)
            }

        @Suppress("TooGenericExceptionCaught")
        private fun saveBytes(
            player: Player,
            container: PersistentDataContainer,
            key: NamespacedKey,
            attempted: ByteArray,
            previous: PreviousBytes,
        ): PlayerProfiles.Write {
            var failure: RuntimeException? = null
            val confirmed =
                try {
                    container.set(key, PersistentDataType.BYTE_ARRAY, attempted)
                    saveAndConfirm(player, key, attempted)
                } catch (problem: RuntimeException) {
                    failure = problem
                    false
                }

            if (!confirmed) {
                val rollback =
                    try {
                        restore(container, key, WriteAttempt(attempted, previous))
                        null
                    } catch (problem: RuntimeException) {
                        problem
                    }

                val problem = failure ?: rollback
                if (problem != null) {
                    diagnostics.report("checkpoint player profiles", player.uniqueId, problem, rollback)
                }
            }

            return confirmed.toWriteResult()
        }

        private fun saveAndConfirm(
            player: Player,
            key: NamespacedKey,
            attempted: ByteArray,
        ): Boolean {
            // Paper logs disk failures internally and returns from saveData even if saving is disabled.
            player.saveData()
            val snapshot = files.readPrimary(player.uniqueId)
            snapshot.failure?.let { throw IllegalStateException("Cannot verify the primary player save", it) }
            return snapshot.contains(key, attempted)
        }

        private fun Boolean.toWriteResult(): PlayerProfiles.Write =
            if (this) PlayerProfiles.Write.WRITTEN else PlayerProfiles.Write.UNAVAILABLE

        private fun restore(
            container: PersistentDataContainer,
            key: NamespacedKey,
            attempt: WriteAttempt,
        ) {
            val current = container.get(key, PersistentDataType.BYTE_ARRAY)
            if (current?.contentEquals(attempt.attempted) == true) {
                if (attempt.previous.present && attempt.previous.bytes != null) {
                    container.set(key, PersistentDataType.BYTE_ARRAY, attempt.previous.bytes)
                } else {
                    container.remove(key)
                }
            }
        }

        private sealed interface MarkerRead {
            data object Missing : MarkerRead

            data object Quarantined : MarkerRead

            data object Corrupt : MarkerRead

            data object Unsupported : MarkerRead
        }

        private sealed interface PreviousRead {
            class Unavailable(
                val failure: RuntimeException,
            ) : PreviousRead

            data object Corrupt : PreviousRead

            data class Available(
                val value: PreviousBytes,
            ) : PreviousRead
        }

        private data class PreviousBytes(
            val present: Boolean,
            val bytes: ByteArray?,
        )

        private data class WriteAttempt(
            val attempted: ByteArray,
            val previous: PreviousBytes,
        )

        private data class Keys(
            val profile: NamespacedKey,
            val quarantine: NamespacedKey,
        )

        private fun decodeQuarantineMarker(encoded: ByteArray): MarkerRead =
            if (encoded.size != MARKER_BYTES) {
                MarkerRead.Corrupt
            } else {
                try {
                    DataInputStream(ByteArrayInputStream(encoded)).use { data ->
                        if (data.readInt() != QUARANTINE_MAGIC) {
                            MarkerRead.Corrupt
                        } else if (data.readInt() != QUARANTINE_VERSION) {
                            MarkerRead.Unsupported
                        } else if (data.available() != 0) {
                            MarkerRead.Corrupt
                        } else {
                            MarkerRead.Quarantined
                        }
                    }
                } catch (_: IOException) {
                    MarkerRead.Corrupt
                }
            }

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

            private const val QUARANTINE_MAGIC = 0x53435152
            private const val QUARANTINE_VERSION = 1
            private const val MARKER_BYTES = Int.SIZE_BYTES * 2
            private val QUARANTINE_MARKER = encodeQuarantineMarker()

            private fun encodeQuarantineMarker(): ByteArray {
                val output = ByteArrayOutputStream()
                DataOutputStream(output).use { data ->
                    data.writeInt(QUARANTINE_MAGIC)
                    data.writeInt(QUARANTINE_VERSION)
                }
                return output.toByteArray()
            }
        }
    }
