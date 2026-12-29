// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

/** Called once per enablement after every component has started, including command publication. */
fun interface StartupCompletion {
    fun onStarted()
}
