// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.inventory.ItemStack
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ItemData
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.io.path.nameWithoutExtension

internal data class PendingBedRefund(
    val id: UUID,
    val playerId: UUID,
    val mainHandSlot: Int?,
    val mode: PlayerMode?,
    val item: ItemData,
) {
    fun decodeItem(): ItemStack =
        ItemStack.deserializeBytes(item.bytes()).also { require(!it.isEmpty && it.amount == 1) }
}

/** Publishes immutable records without replacing existing recovery data. */
internal class BedRefundStore(
    private val directory: Path,
    private val logger: Logger,
) {
    fun load(): List<PendingBedRefund> {
        if (Files.notExists(directory)) {
            return emptyList()
        }

        return try {
            Files.newDirectoryStream(directory, "*.bin").use { files ->
                files.mapNotNull(::read)
            }
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot list bed refunds in $directory.", failure)
            emptyList()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun write(refund: PendingBedRefund): Boolean =
        try {
            val encoded = refund.item.bytes()
            require(encoded.size in 1..MAX_ITEM_BYTES) { "Bed refund exceeds the item record size limit" }
            require(refund.mainHandSlot == null || refund.mainHandSlot in 0..LAST_HOTBAR_SLOT)

            Files.createDirectories(directory)
            val staged = Files.createTempFile(directory, "${refund.id}-", ".tmp")
            try {
                writeRecord(staged, refund, encoded)
                // ATOMIC_MOVE may replace an existing target. A hard link publishes a complete file exclusively.
                Files.createLink(path(refund.id), staged)
            } finally {
                clearStagingFile(staged)
            }

            true
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot save bed refund ${refund.id}.", failure)
            false
        } catch (failure: RuntimeException) {
            logger.log(Level.SEVERE, "Cannot publish bed refund ${refund.id}.", failure)
            false
        }

    fun remove(refund: PendingBedRefund): Boolean =
        try {
            val path = path(refund.id)
            when {
                Files.notExists(path, LinkOption.NOFOLLOW_LINKS) -> true
                read(path) != refund -> false
                else -> {
                    Files.deleteIfExists(path)
                    true
                }
            }
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot clear the completed bed refund ${refund.id}.", failure)
            false
        }

    private fun writeRecord(
        staged: Path,
        refund: PendingBedRefund,
        encoded: ByteArray,
    ) {
        FileOutputStream(staged.toFile()).use { file ->
            val data = DataOutputStream(file)
            data.writeInt(PROFILE_VERSION)
            data.writeLong(refund.playerId.mostSignificantBits)
            data.writeLong(refund.playerId.leastSignificantBits)
            data.writeByte(refund.mainHandSlot ?: OFF_HAND)
            data.writeByte(bedRefundModeCode(refund.mode))
            data.write(encoded)
            data.flush()
            file.fd.sync()
        }
    }

    private fun clearStagingFile(staged: Path) {
        try {
            Files.deleteIfExists(staged)
        } catch (failure: IOException) {
            logger.log(Level.WARNING, "Cannot clear bed refund staging file $staged.", failure)
        } catch (failure: SecurityException) {
            logger.log(Level.WARNING, "Cannot clear bed refund staging file $staged.", failure)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun read(path: Path): PendingBedRefund? =
        try {
            val id = UUID.fromString(path.nameWithoutExtension)
            require(id.toString() == path.nameWithoutExtension && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            DataInputStream(Files.newInputStream(path)).use { data ->
                val version = data.readInt()
                if (version != PROFILE_VERSION) {
                    logger.warning("Bed refund $path has format $version and requires manual recovery.")
                    return@use null
                }

                val playerId = UUID(data.readLong(), data.readLong())
                val slot = data.readByte().toInt()
                require(slot in OFF_HAND..LAST_HOTBAR_SLOT) { "Invalid hand slot $slot" }
                val mode = decodeMode(data.readUnsignedByte())
                val encoded = data.readNBytes(MAX_ITEM_BYTES + 1)
                require(encoded.size in 1..MAX_ITEM_BYTES) { "Invalid bed refund item record size" }
                val refund = PendingBedRefund(id, playerId, slot.takeUnless { it == OFF_HAND }, mode, ItemData(encoded))
                refund.decodeItem()
                if (mode == null) {
                    logger.warning("Bed refund $path has no confirmed debit profile and requires manual recovery.")
                }

                refund
            }
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot read bed refund $path.", failure)
            null
        } catch (failure: RuntimeException) {
            logger.log(Level.SEVERE, "Cannot decode bed refund $path.", failure)
            null
        }

    private fun path(id: UUID): Path = directory.resolve("$id.bin")

    private companion object {
        const val PROFILE_VERSION = 3
        const val MAX_ITEM_BYTES = 2_097_152
        const val OFF_HAND = -1
        const val LAST_HOTBAR_SLOT = 8
    }
}

private const val MANUAL_MODE = 0
private const val SURVIVAL_MODE = 1
private const val CREATIVE_MODE = 2
private const val ADVENTURE_MODE = 3

internal fun bedRefundModeCode(mode: PlayerMode?): Int =
    when (mode) {
        null -> MANUAL_MODE
        PlayerMode.SURVIVAL -> SURVIVAL_MODE
        PlayerMode.CREATIVE -> CREATIVE_MODE
        PlayerMode.ADVENTURE -> ADVENTURE_MODE
        PlayerMode.SPECTATOR -> error("Spectator cannot own a bed refund")
    }

private fun decodeMode(code: Int): PlayerMode? =
    when (code) {
        MANUAL_MODE -> null
        SURVIVAL_MODE -> PlayerMode.SURVIVAL
        CREATIVE_MODE -> PlayerMode.CREATIVE
        ADVENTURE_MODE -> PlayerMode.ADVENTURE
        else -> throw IllegalArgumentException("Unknown bed refund mode $code")
    }
