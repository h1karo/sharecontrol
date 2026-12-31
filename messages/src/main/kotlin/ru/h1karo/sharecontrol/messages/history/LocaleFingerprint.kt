// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import java.security.MessageDigest
import java.util.HexFormat

/** History and marker identity uses length-prefixed UTF-16 code units in big-endian order. */
internal fun localeFingerprint(values: Iterable<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (value in values) {
        digest.update("${value.length}:".toByteArray(Charsets.US_ASCII))
        for (char in value) {
            digest.update((char.code ushr Byte.SIZE_BITS).toByte())
            digest.update(char.code.toByte())
        }
    }

    return HexFormat.of().formatHex(digest.digest())
}
