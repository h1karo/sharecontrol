// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonObject

internal fun uploadedAsset(
    name: String,
    id: Long,
    size: Long,
    digest: String? = null,
): JsonObject =
    JsonObject().apply {
        addProperty("name", name)
        addProperty("id", id)
        addProperty("size", size)
        addProperty("state", "uploaded")
        digest?.let { addProperty("digest", it) }
    }
