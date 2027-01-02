// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import java.io.IOException
import java.nio.file.Path

class LocaleMaintenanceException internal constructor(
    val path: Path,
    override val cause: IOException,
    internal val partial: LocaleResult.Approval? = null,
) : Exception("Locale operation failed for $path", cause)
