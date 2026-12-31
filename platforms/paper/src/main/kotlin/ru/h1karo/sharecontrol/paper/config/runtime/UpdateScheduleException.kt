// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config.runtime

internal class UpdateScheduleException(
    cause: RuntimeException,
) : IllegalStateException("Cannot schedule update checks: ${cause.message}", cause)
