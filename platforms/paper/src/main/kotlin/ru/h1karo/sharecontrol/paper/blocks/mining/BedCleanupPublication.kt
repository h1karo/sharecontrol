// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.mining

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

/** One dismantling attempt. A pre-existing key is never evidence of a write by this attempt. */
internal class BedCleanupPublication {
    private var issued: NamespacedKey? = null
    private var intended: ByteArray? = null

    class Failure(
        val confirmed: Boolean,
        cause: RuntimeException,
    ) : RuntimeException("Bed cleanup publication failed (confirmed=$confirmed)", cause)

    /**
     * Return only after confirming the complete intent. Retry with newly resolved storage.
     * @throws Failure on conflict or storage failure, including a confirmed write that threw.
     */
    @Suppress("TooGenericExceptionCaught")
    @Throws(Failure::class)
    fun publish(
        storage: PersistentDataContainer,
        key: NamespacedKey,
        encoded: ByteArray,
    ) {
        val present =
            try {
                storage.has(key)
            } catch (failure: RuntimeException) {
                throw Failure(false, failure)
            }

        if (present && (issued != key || !intended.contentEquals(encoded))) {
            throw Failure(false, IllegalStateException("Existing cleanup at $key"))
        }

        val writeFailure = if (present) null else write(storage, key, encoded)
        confirm(storage, key, encoded, writeFailure)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun write(
        storage: PersistentDataContainer,
        key: NamespacedKey,
        encoded: ByteArray,
    ): RuntimeException? {
        issued = key
        intended = encoded.copyOf()
        return try {
            storage.set(key, PersistentDataType.BYTE_ARRAY, encoded.copyOf())
            null
        } catch (failure: RuntimeException) {
            failure
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun confirm(
        storage: PersistentDataContainer,
        key: NamespacedKey,
        encoded: ByteArray,
        writeFailure: RuntimeException?,
    ) {
        try {
            val stored = storage.get(key, PersistentDataType.BYTE_ARRAY)
            if (stored == null && !storage.has(key)) {
                issued = null
            }

            check(stored.contentEquals(encoded)) { "Unconfirmed cleanup at $key" }
        } catch (readFailure: RuntimeException) {
            val failure = Failure(false, writeFailure ?: readFailure)
            if (writeFailure != null) {
                failure.addSuppressed(readFailure)
            }

            throw failure
        }

        if (writeFailure != null) {
            throw Failure(true, writeFailure)
        }
    }
}
