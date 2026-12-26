// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.inventory.ItemStack
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ItemData
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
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
        ItemStack.deserializeBytes(item.bytes()).also {
            require(!it.isEmpty && it.amount == 1)
        }
}

/** Publishes immutable records on the server thread without replacing existing recovery data. */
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
            publish(refund.id, BedRefundRecordCodec.encode(refund))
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
                Files.notExists(path, LinkOption.NOFOLLOW_LINKS) -> {
                    true
                }

                read(path) != refund -> {
                    false
                }

                else -> {
                    Files.deleteIfExists(path)
                    true
                }
            }
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot clear the completed bed refund ${refund.id}.", failure)
            false
        }

    private fun publish(
        id: UUID,
        encoded: ByteArray,
    ) {
        val target = path(id)
        if (matches(target, encoded)) {
            return
        }

        Files.createDirectories(directory)
        val staged = directory.resolve("$id.staged")
        stage(staged, encoded)
        // ATOMIC_MOVE can replace a target. The server thread is this directory's sole writer while running.
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw FileAlreadyExistsException(target.toString(), staged.toString(), "Staged refund was preserved")
        }

        Files.move(staged, target, ATOMIC_MOVE)
    }

    private fun stage(
        path: Path,
        encoded: ByteArray,
    ) {
        val create = Files.notExists(path, LinkOption.NOFOLLOW_LINKS)
        if (!create && !matches(path, encoded)) {
            throw FileAlreadyExistsException(path.toString())
        }

        val options: Set<OpenOption> =
            if (create) setOf(CREATE_NEW, WRITE, LinkOption.NOFOLLOW_LINKS) else setOf(WRITE, LinkOption.NOFOLLOW_LINKS)
        FileChannel.open(path, options).use { file ->
            if (create) {
                Channels.newOutputStream(file).write(encoded)
            }

            file.force(true)
        }
    }

    private fun matches(
        path: Path,
        encoded: ByteArray,
    ): Boolean {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return false
        }

        return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
            input.readNBytes(encoded.size + 1).contentEquals(encoded)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun read(path: Path): PendingBedRefund? =
        try {
            val id = UUID.fromString(path.nameWithoutExtension)
            require(id.toString() == path.nameWithoutExtension && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            val encoded =
                Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                    input.readNBytes(BedRefundRecordCodec.MAX_RECORD_BYTES + 1)
                }
            val version = ByteBuffer.wrap(encoded).int
            if (version == BedRefundRecordCodec.VERSION) {
                val refund = BedRefundRecordCodec.decode(id, encoded)
                refund.decodeItem()
                if (refund.mode == null) {
                    logger.warning("Bed refund $path has no confirmed debit profile and requires manual recovery.")
                }

                refund
            } else {
                logger.warning("Bed refund $path has format $version and requires manual recovery.")
                null
            }
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot read bed refund $path.", failure)
            null
        } catch (failure: RuntimeException) {
            logger.log(Level.SEVERE, "Cannot decode bed refund $path.", failure)
            null
        }

    private fun path(id: UUID): Path = directory.resolve("$id.bin")
}

internal object BedRefundRecordCodec {
    const val VERSION = 3
    private const val HEADER_BYTES = Int.SIZE_BYTES + 2 * Long.SIZE_BYTES + 2 * Byte.SIZE_BYTES
    private const val CHECKSUM_BYTES = 32
    private const val MAX_ITEM_BYTES = 2_097_152
    const val MAX_RECORD_BYTES = HEADER_BYTES + MAX_ITEM_BYTES + CHECKSUM_BYTES
    private const val OFF_HAND = -1
    private const val LAST_HOTBAR_SLOT = 8

    fun encode(refund: PendingBedRefund): ByteArray {
        val item = refund.item.bytes()
        require(item.size in 1..MAX_ITEM_BYTES) { "Invalid bed refund item record size" }
        require(refund.mainHandSlot == null || refund.mainHandSlot in 0..LAST_HOTBAR_SLOT)

        val encoded = ByteArray(HEADER_BYTES + item.size + CHECKSUM_BYTES)
        val data = ByteBuffer.wrap(encoded)
        data.putInt(VERSION)
        data.putLong(refund.playerId.mostSignificantBits)
        data.putLong(refund.playerId.leastSignificantBits)
        data.put((refund.mainHandSlot ?: OFF_HAND).toByte())
        data.put(bedRefundModeCode(refund.mode).toByte())
        data.put(item)
        data.put(checksum(refund.id, encoded, data.position()))
        return encoded
    }

    fun decode(
        id: UUID,
        encoded: ByteArray,
    ): PendingBedRefund {
        require(encoded.size in (HEADER_BYTES + CHECKSUM_BYTES + 1)..MAX_RECORD_BYTES) { "Invalid bed refund size" }
        val payloadSize = encoded.size - CHECKSUM_BYTES
        val expected = encoded.copyOfRange(payloadSize, encoded.size)
        require(expected.contentEquals(checksum(id, encoded, payloadSize))) { "Bed refund checksum does not match" }

        val data = ByteBuffer.wrap(encoded, 0, payloadSize)
        require(data.int == VERSION) { "Unsupported bed refund format" }
        val playerId = UUID(data.long, data.long)
        val slot = data.get().toInt()
        require(slot in OFF_HAND..LAST_HOTBAR_SLOT) { "Invalid hand slot $slot" }
        val mode = decodeMode(data.get().toInt())
        val item = ByteArray(data.remaining()).also { data.get(it) }
        return PendingBedRefund(id, playerId, slot.takeUnless { it == OFF_HAND }, mode, ItemData(item))
    }

    private fun checksum(
        id: UUID,
        encoded: ByteArray,
        payloadSize: Int,
    ): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(id.toString().toByteArray(Charsets.US_ASCII))
        digest.update(encoded, 0, payloadSize)
        return digest.digest()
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
