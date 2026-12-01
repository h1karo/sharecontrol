// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.StringReader

internal fun parseReleaseJson(json: String): JsonElement =
    try {
        JsonReader(StringReader(json)).use { reader ->
            reader.strictness = Strictness.STRICT
            val result = readValue(reader)
            require(reader.peek() == JsonToken.END_DOCUMENT) {
                "Release metadata has trailing JSON content"
            }

            result
        }
    } catch (failure: IOException) {
        throw IllegalArgumentException("Release metadata is not valid JSON", failure)
    } catch (failure: JsonParseException) {
        throw IllegalArgumentException("Release metadata is not valid JSON", failure)
    }

private fun readValue(reader: JsonReader): JsonElement =
    when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val obj = JsonObject()
            reader.beginObject()

            while (reader.hasNext()) {
                val name = reader.nextName()
                require(!obj.has(name)) { "Duplicate JSON field at ${reader.path}" }

                obj.add(name, readValue(reader))
            }

            reader.endObject()
            obj
        }

        JsonToken.BEGIN_ARRAY -> {
            val array = JsonArray()
            reader.beginArray()

            while (reader.hasNext()) {
                array.add(readValue(reader))
            }

            reader.endArray()
            array
        }

        JsonToken.STRING, JsonToken.NUMBER, JsonToken.BOOLEAN, JsonToken.NULL -> {
            JsonParser.parseReader(reader)
        }

        else -> {
            throw IllegalArgumentException("Expected a JSON value at ${reader.path}")
        }
    }
