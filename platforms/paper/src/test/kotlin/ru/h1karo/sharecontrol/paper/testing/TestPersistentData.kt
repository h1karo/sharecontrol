// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.testing

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** Direct seeding and inspection bypass simulated provider failures. Only built-in PDC types are used. */
internal open class TestPersistentData : InvocationHandler {
    private val values = mutableMapOf<NamespacedKey, StoredValue>()

    fun container(): PersistentDataContainer =
        Proxy.newProxyInstance(
            PersistentDataContainer::class.java.classLoader,
            arrayOf(PersistentDataContainer::class.java),
            this,
        ) as PersistentDataContainer

    override fun invoke(
        proxy: Any,
        method: Method,
        args: Array<out Any?>?,
    ): Any? {
        val input = args.orEmpty()
        val key = input.firstOrNull() as? NamespacedKey

        return when (method.name) {
            "has" -> has(key, input)
            "get" -> read(requireNotNull(key), input[1] as PersistentDataType<*, *>)
            "set" -> write(requireNotNull(key), input[1] as PersistentDataType<*, *>, requireNotNull(input[2]))
            "remove" -> remove(requireNotNull(key))
            "getKeys" -> values.keys.toSet()
            "isEmpty" -> values.isEmpty()
            else -> error("Unexpected PersistentDataContainer call: ${method.name}")
        }
    }

    fun has(key: NamespacedKey): Boolean = key in values

    fun bytes(key: NamespacedKey): ByteArray = values.getValue(key).value as ByteArray

    fun string(key: NamespacedKey): String = values.getValue(key).value as String

    fun putBytes(
        key: NamespacedKey,
        bytes: ByteArray,
    ) {
        values[key] = StoredValue(PersistentDataType.BYTE_ARRAY, bytes.copyOf())
    }

    fun putString(
        key: NamespacedKey,
        value: String,
    ) {
        values[key] = StoredValue(PersistentDataType.STRING, value)
    }

    private fun has(
        key: NamespacedKey?,
        input: Array<out Any?>,
    ): Boolean {
        val stored = key?.let(values::get) ?: return false
        return input.size == 1 || stored.type == input[1]
    }

    protected open fun read(
        key: NamespacedKey,
        type: PersistentDataType<*, *>,
    ): Any? {
        val stored = values[key] ?: return null
        require(stored.type == type) { "Unexpected type for $key" }
        return stored.value
    }

    protected open fun write(
        key: NamespacedKey,
        type: PersistentDataType<*, *>,
        value: Any,
    ) {
        values[key] = StoredValue(type, value)
    }

    protected open fun remove(key: NamespacedKey) {
        values.remove(key)
    }

    private data class StoredValue(
        val type: PersistentDataType<*, *>,
        val value: Any,
    )
}
