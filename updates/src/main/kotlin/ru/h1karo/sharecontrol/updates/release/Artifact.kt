// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

class Artifact(
    val file: String,
    val sha256: String,
    val minimumJava: Int,
    testedEnvironments: List<TestedEnvironment>,
) {
    val testedEnvironments: List<TestedEnvironment> = java.util.List.copyOf(testedEnvironments)
}
