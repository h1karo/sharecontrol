// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

/** Storage could not establish or persist a mark. Recovery failures stay on the original cause. */
class BlockMarkUnavailableException(
    cause: Throwable? = null,
) : RuntimeException("Block mark storage unavailable", cause)
