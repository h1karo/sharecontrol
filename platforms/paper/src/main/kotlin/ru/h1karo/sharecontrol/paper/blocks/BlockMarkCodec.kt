// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Versioned payload codec for an individual chunk-owned block mark. */
internal object BlockMarkCodec {
    private const val MAGIC = 0x5343424D
    private const val VERSION = 1
    private const val MAX_MATERIAL_KEY_BYTES = 128
    private const val UUID_BYTES = 16

    fun encode(mark: BlockMark): ByteArray {
        val materialBytes = mark.materialKey.toByteArray(StandardCharsets.UTF_8)
        require(isValidMaterialKey(mark.materialKey, materialBytes.size)) {
            "Invalid persisted block material key '${mark.materialKey}'"
        }

        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeInt(VERSION)
            data.writeShort(materialBytes.size)
            data.write(materialBytes)
            data.writeLong(mark.attribution.playerId.mostSignificantBits)
            data.writeLong(mark.attribution.playerId.leastSignificantBits)
        }

        return output.toByteArray()
    }

    fun decode(encoded: ByteArray): DecodeResult =
        try {
            decodeVersionOne(encoded)
        } catch (_: IOException) {
            DecodeResult.Malformed
        } catch (_: IllegalArgumentException) {
            DecodeResult.Malformed
        }

    private fun decodeVersionOne(encoded: ByteArray): DecodeResult =
        if (encoded.size < HEADER_BYTES + UUID_BYTES) {
            DecodeResult.Malformed
        } else {
            DataInputStream(ByteArrayInputStream(encoded)).use { data ->
                when {
                    data.readInt() != MAGIC -> DecodeResult.Malformed
                    data.readInt() != VERSION -> DecodeResult.UnsupportedVersion
                    else -> decodeVersionOnePayload(encoded, data)
                }
            }
        }

    private fun decodeVersionOnePayload(
        encoded: ByteArray,
        data: DataInputStream,
    ): DecodeResult {
        val materialByteCount = data.readUnsignedShort()
        val validRecordLength =
            materialByteCount in 1..MAX_MATERIAL_KEY_BYTES &&
                encoded.size == HEADER_BYTES + materialByteCount + UUID_BYTES

        return if (!validRecordLength) {
            DecodeResult.Malformed
        } else {
            val materialBytes = ByteArray(materialByteCount)
            data.readFully(materialBytes)
            val materialKey = decodeUtf8(materialBytes)

            if (materialKey == null || !isValidMaterialKey(materialKey, materialByteCount)) {
                DecodeResult.Malformed
            } else {
                val playerId = UUID(data.readLong(), data.readLong())
                DecodeResult.Decoded(BlockMark(materialKey, BlockAttribution(playerId)))
            }
        }
    }

    private fun decodeUtf8(bytes: ByteArray): String? =
        try {
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }

    private fun isValidMaterialKey(
        materialKey: String,
        byteCount: Int,
    ): Boolean = byteCount in 1..MAX_MATERIAL_KEY_BYTES && materialKey.matches(MATERIAL_KEY)

    sealed interface DecodeResult {
        data class Decoded(
            val mark: BlockMark,
        ) : DecodeResult

        data object UnsupportedVersion : DecodeResult

        data object Malformed : DecodeResult
    }

    private const val HEADER_BYTES = Int.SIZE_BYTES * 2 + Short.SIZE_BYTES
    private val MATERIAL_KEY = Regex("[a-z0-9._-]+:[a-z0-9/._-]+|[a-z0-9._-]+")
}
