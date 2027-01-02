// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

import java.util.UUID

/** Observations can precede their world notifications and arrive in a different order. */
internal class WorldVisits {
    var current = WorldVisit()
        private set
    private var world: UUID? = null
    private var outstanding = 0
    private var possibleReturn = false
    private var portalDeparture: WorldVisit? = null

    /** Even a cancelled teleport can reveal a previous move. Only the live world proves movement. */
    fun observeLiveWorld(liveWorld: UUID) {
        if (world == null) {
            world = liveWorld
        } else if (liveWorld != world) {
            startVisit(liveWorld)
            outstanding++
        }
    }

    fun beginEndPortal() {
        portalDeparture = current
    }

    /** A later portal in the same visit still gets a check of its own. */
    fun finishEndPortal(): WorldVisit? {
        val departure = portalDeparture
        portalDeparture = null
        return current.takeIf { departure != null && it !== departure && it.check != null }
    }

    fun handleWorldNotification(
        from: UUID,
        liveWorld: UUID,
    ): Boolean {
        if (liveWorld == world && outstanding > 0) {
            outstanding--
            // Respawn can check an observed arrival before the world listener receives it.
            return current.check == null
        }

        // Without a teleport, an older arrival and a nested return can both report (B, A).
        // Our own cleanup proves reentry immediately. Otherwise wait for the outgoing (A, A).
        val changed =
            when {
                liveWorld != world -> true
                from == world -> possibleReturn
                else -> current.clearingItem
            }
        if (changed) {
            startVisit(liveWorld)
        } else {
            possibleReturn = from != world
        }

        return changed
    }

    private fun startVisit(liveWorld: UUID) {
        world = liveWorld
        current = WorldVisit()
        possibleReturn = false
    }

    class WorldVisit {
        var check: Check? = null
            private set
        var clearingItem = false
            private set

        fun beginCheck(): Check = Check().also { check = it }

        fun duringItemCleanup(cleanup: () -> Unit) {
            val previous = clearingItem
            clearingItem = true
            try {
                cleanup()
            } finally {
                clearingItem = previous
            }
        }

        /** Cleanup or a reservation may precede the first setter for this check. */
        class Check {
            var requested = false
                private set

            fun recordRequest() {
                requested = true
            }
        }
    }
}
