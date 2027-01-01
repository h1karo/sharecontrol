// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import java.util.UUID

internal class ModeLedger(
    private val primary: UUID,
) : PlayerProfiles {
    var beforeWrite: () -> Unit = {}
    var failWrites = false
    var beforeQuarantine: () -> Unit = {}
    var failQuarantine = false
    private val profiles = mutableMapOf<UUID, ProfileRecord>()
    val saved: ProfileRecord?
        get() = profiles[primary]
    var writes = 0
        private set
    private val markers = mutableSetOf<UUID>()
    val quarantined: Boolean
        get() = primary in markers

    override fun read(playerId: UUID): PlayerProfiles.Read =
        if (playerId in markers) {
            PlayerProfiles.Read.Quarantined
        } else {
            profiles[playerId]?.let { PlayerProfiles.Read.Valid(it) } ?: PlayerProfiles.Read.Missing
        }

    override fun write(
        playerId: UUID,
        record: ProfileRecord,
    ) {
        beforeWrite()
        if (failWrites) {
            throw PlayerProfiles.SaveException(PlayerProfiles.SaveException.Reason.UNAVAILABLE)
        }

        profiles[playerId] = record
        writes++
    }

    override fun quarantine(playerId: UUID) {
        beforeQuarantine()
        if (failQuarantine) {
            throw PlayerProfiles.SaveException(PlayerProfiles.SaveException.Reason.UNCONFIRMED)
        }

        markers += playerId
    }
}
