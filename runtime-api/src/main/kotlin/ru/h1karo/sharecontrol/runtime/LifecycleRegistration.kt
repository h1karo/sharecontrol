// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

import com.google.inject.Provider

internal class LifecycleRegistration(
    val stage: StartupStage,
    val provider: Provider<out LifecycleComponent>,
)
