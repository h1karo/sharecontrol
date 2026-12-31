// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

/** A configuration failure with the YAML path that needs correction. */
class PluginConfigurationException(
    val path: String,
    detail: String,
    cause: Throwable? = null,
) : IllegalArgumentException("$path: $detail", cause)
