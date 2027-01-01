// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import java.nio.ByteBuffer

internal object QuarantineMarkerCodec {
    private const val MAGIC = 0x53435152
    private const val VERSION = 1
    private const val SIZE = Int.SIZE_BYTES * 2

    fun encode(): ByteArray {
        val output = ByteBuffer.allocate(SIZE)
        output.putInt(MAGIC)
        output.putInt(VERSION)
        return output.array()
    }

    fun decode(encoded: ByteArray): Result {
        val input = ByteBuffer.wrap(encoded)
        return when {
            encoded.size != SIZE -> Result.CORRUPT
            input.getInt(0) != MAGIC -> Result.CORRUPT
            input.getInt(Int.SIZE_BYTES) != VERSION -> Result.UNSUPPORTED
            else -> Result.VALID
        }
    }

    enum class Result {
        VALID,
        CORRUPT,
        UNSUPPORTED,
    }
}
