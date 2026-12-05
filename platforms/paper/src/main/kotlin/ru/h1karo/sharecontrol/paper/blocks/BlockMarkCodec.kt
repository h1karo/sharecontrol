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
    private const val ATTRIBUTION_ONLY_VERSION = 1
    private const val REVISION_VERSION = 2
    private const val MAX_MATERIAL_KEY_BYTES = 128
    private const val UUID_BYTES = 16

    fun encode(mark: BlockMark): ByteArray {
        val materialBytes = mark.materialKey.toByteArray(StandardCharsets.UTF_8)
        require(isValidMaterialKey(mark.materialKey, materialBytes.size)) {
            "Invalid persisted block material key '${mark.materialKey}'"
        }

        val revision = mark.revision
        val version = if (revision == null) ATTRIBUTION_ONLY_VERSION else REVISION_VERSION
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeInt(version)
            data.writeShort(materialBytes.size)
            data.write(materialBytes)
            data.writeLong(mark.attribution.playerId.mostSignificantBits)
            data.writeLong(mark.attribution.playerId.leastSignificantBits)
            if (revision != null) {
                data.writeLong(revision.mostSignificantBits)
                data.writeLong(revision.leastSignificantBits)
            }
        }

        return output.toByteArray()
    }

    fun decode(encoded: ByteArray): DecodeResult =
        try {
            decodeRecord(encoded)
        } catch (_: IOException) {
            DecodeResult.Malformed
        } catch (_: IllegalArgumentException) {
            DecodeResult.Malformed
        }

    private fun decodeRecord(encoded: ByteArray): DecodeResult =
        DataInputStream(ByteArrayInputStream(encoded)).use { data ->
            if (data.readInt() != MAGIC) {
                DecodeResult.Malformed
            } else {
                when (data.readInt()) {
                    ATTRIBUTION_ONLY_VERSION -> decodePayload(encoded, data, hasRevision = false)
                    REVISION_VERSION -> decodePayload(encoded, data, hasRevision = true)
                    else -> DecodeResult.UnsupportedVersion
                }
            }
        }

    private fun decodePayload(
        encoded: ByteArray,
        data: DataInputStream,
        hasRevision: Boolean,
    ): DecodeResult {
        val materialByteCount = data.readUnsignedShort()
        val identityBytes = if (hasRevision) UUID_BYTES * 2 else UUID_BYTES
        val validRecordLength =
            materialByteCount in 1..MAX_MATERIAL_KEY_BYTES &&
                encoded.size == HEADER_BYTES + materialByteCount + identityBytes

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
                val revision = if (hasRevision) UUID(data.readLong(), data.readLong()) else null
                DecodeResult.Decoded(BlockMark(materialKey, BlockAttribution(playerId), revision))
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
