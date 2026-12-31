// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

/** Reads the manifest only when selection reaches this tag. */
internal class ReleaseCandidate(
    val tag: String,
    val readManifest: () -> Release,
)
