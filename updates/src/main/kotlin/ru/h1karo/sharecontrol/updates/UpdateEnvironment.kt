// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.updates.release.SelectionInput

/** Supplies immutable platform facts for a release check, or null when the build is unknown. */
fun interface UpdateEnvironment {
    fun findSelectionInput(): SelectionInput?
}
