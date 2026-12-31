// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

class Release(
    val version: String,
    val channel: String,
    artifacts: List<Artifact>,
) {
    val artifacts: List<Artifact> = java.util.List.copyOf(artifacts)
}
