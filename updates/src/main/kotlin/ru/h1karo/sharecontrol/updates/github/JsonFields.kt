// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

internal fun JsonElement.asJsonObject(description: String): JsonObject {
    require(isJsonObject) { "$description must be a JSON object" }
    return asJsonObject
}

internal fun JsonElement.asJsonArray(description: String): JsonArray {
    require(isJsonArray) { "$description must be a JSON array" }
    return asJsonArray
}

internal fun JsonObject.requiredArray(name: String): JsonArray {
    val value =
        get(name)?.takeUnless(JsonElement::isJsonNull)
            ?: throw IllegalArgumentException("Required array '$name' is missing")
    return value.asJsonArray("'$name'")
}

internal fun JsonObject.requiredString(name: String): String {
    val value = optionalString(name)
    return requireNotNull(value) { "Missing $name" }
}

internal fun JsonObject.optionalString(name: String): String? {
    val value = get(name)?.takeUnless(JsonElement::isJsonNull) ?: return null

    require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "'$name' must be a string" }
    return value.asString
}

internal fun JsonObject.requiredInt(name: String): Int {
    val value = requiredLong(name)
    require(value in Int.MIN_VALUE..Int.MAX_VALUE) { "Integer out of range: $name" }
    return value.toInt()
}

internal fun JsonObject.requiredLong(name: String): Long {
    val number = get(name)
    require(number != null && number.isJsonPrimitive) { "Expected integer: $name" }

    val primitive = number.asJsonPrimitive
    require(primitive.isNumber) { "Expected integer: $name" }
    return requireNotNull(number.asString.toLongOrNull()) { "Invalid integer: $name" }
}

internal fun JsonObject.requiredBoolean(name: String): Boolean {
    val value =
        get(name)?.takeUnless(JsonElement::isJsonNull)
            ?: throw IllegalArgumentException("Required boolean '$name' is missing")
    require(value.isJsonPrimitive) { "'$name' must be a boolean" }

    val primitive = value.asJsonPrimitive
    require(primitive.isBoolean) { "'$name' must be a boolean" }
    return primitive.asBoolean
}
