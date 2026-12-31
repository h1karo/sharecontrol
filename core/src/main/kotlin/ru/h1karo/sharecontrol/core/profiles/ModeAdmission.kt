// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.context.WorldId

/** Admission facts for the world in which the mode would become active. */
data class ModeAdmission(
    val world: WorldId,
    val requested: ProfileMode,
    val permission: ActionAccessResult,
    val creativeAllowed: Boolean,
    val forceSurvival: Boolean = false,
) {
    fun allowed(): Boolean {
        if (forceSurvival && requested == ProfileMode.SURVIVAL) {
            return true
        }

        return permission == ActionAccessResult.Allowed && permitsRequestedMode()
    }

    private fun permitsRequestedMode(): Boolean = requested != ProfileMode.CREATIVE || creativeAllowed
}
