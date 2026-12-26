// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.io.path.nameWithoutExtension

internal data class PendingBedRefund(
    val id: UUID,
    val playerId: UUID,
    val mainHandSlot: Int?,
    val item: ItemStack,
)

/** One durable record per refund. A cancelled item spawn leaves this record unchanged. */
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

    fun write(refund: PendingBedRefund): Boolean =
        try {
            val encoded = refund.item.serializeAsBytes()
            if (encoded.size > MAX_ITEM_BYTES) {
                throw IOException("Bed refund exceeds the item record size limit")
            }

            Files.createDirectories(directory)
            val staged = directory.resolve("${refund.id}.tmp")
            FileOutputStream(staged.toFile()).use { file ->
                val data = DataOutputStream(file)
                data.writeInt(if (refund.item.type == Material.WHITE_BED) WHITE_BED_VERSION else CONTEXT_ITEM_VERSION)
                data.writeLong(refund.playerId.mostSignificantBits)
                data.writeLong(refund.playerId.leastSignificantBits)
                data.writeByte(refund.mainHandSlot ?: OFF_HAND)
                data.write(encoded)
                data.flush()
                file.fd.sync()
            }
            Files.move(staged, path(refund.id), StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot save bed refund ${refund.id}.", failure)
            false
        }

    fun remove(id: UUID): Boolean =
        try {
            Files.deleteIfExists(path(id))
            true
        } catch (failure: IOException) {
            logger.log(Level.SEVERE, "Cannot clear the completed bed refund $id.", failure)
            false
        }

    @Suppress("TooGenericExceptionCaught")
    private fun read(path: Path): PendingBedRefund? =
        try {
            val id = UUID.fromString(path.nameWithoutExtension)
            DataInputStream(Files.newInputStream(path)).use { data ->
                val version = data.readInt()
                require(version == WHITE_BED_VERSION || version == CONTEXT_ITEM_VERSION) {
                    "Unsupported bed refund format"
                }
                val playerId = UUID(data.readLong(), data.readLong())
                val slot = data.readByte().toInt()
                require(slot in OFF_HAND..LAST_HOTBAR_SLOT) { "Invalid hand slot $slot" }
                val encoded = data.readNBytes(MAX_ITEM_BYTES + 1)
                require(encoded.size <= MAX_ITEM_BYTES) { "Bed refund exceeds the item record size limit" }
                val item = ItemStack.deserializeBytes(encoded)
                require(!item.isEmpty && item.amount == 1) { "Expected one consumed item" }
                require(version == CONTEXT_ITEM_VERSION || item.type == Material.WHITE_BED) { "Expected a white bed" }
                PendingBedRefund(id, playerId, slot.takeUnless { it == OFF_HAND }, item)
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
        const val WHITE_BED_VERSION = 1
        const val CONTEXT_ITEM_VERSION = 2
        const val MAX_ITEM_BYTES = 2_097_152
        const val OFF_HAND = -1
        const val LAST_HOTBAR_SLOT = 8
    }
}
