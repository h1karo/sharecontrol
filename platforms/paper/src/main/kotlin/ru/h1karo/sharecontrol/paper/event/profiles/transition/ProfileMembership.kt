// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

/** World notifications and deferred attempts belong to one login, even if Paper reuses the player. */
internal class ProfileMembership {
    val visits = WorldVisits()

    private var recheck: PolicyRecheck? = null

    /** A later restriction still matters until another attempt, check or visit takes over. */
    fun setPolicyRecheck(attempt: Attempt?) {
        recheck = attempt?.let { PolicyRecheck(it, visits.current) }
    }

    fun canRecheck(attempt: Attempt): Boolean {
        val pending = recheck ?: return false
        return pending.attempt === attempt && pending.visit === visits.current && pending.check === visits.current.check
    }

    private class PolicyRecheck(
        val attempt: Attempt,
        val visit: WorldVisits.WorldVisit,
    ) {
        val check = visit.check
    }

    /** Vetoed attempts can reuse both the generation and the exact journal contents. */
    class Attempt(
        val membership: ProfileMembership,
        val fallbackVisit: WorldVisits.WorldVisit?,
    )
}
