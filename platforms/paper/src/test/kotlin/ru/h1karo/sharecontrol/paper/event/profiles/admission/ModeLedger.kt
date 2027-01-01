// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import java.util.UUID

internal class ModeLedger : PlayerProfiles {
    var beforeWrite: () -> Unit = {}
    var failWrites = false
    var failQuarantine = false
    var saved: ProfileRecord? = null
        private set
    var writes = 0
        private set
    var quarantined = false
        private set

    override fun read(playerId: UUID): PlayerProfiles.Read =
        if (quarantined) {
            PlayerProfiles.Read.Quarantined
        } else {
            saved?.let { PlayerProfiles.Read.Valid(it) } ?: PlayerProfiles.Read.Missing
        }

    override fun write(
        playerId: UUID,
        record: ProfileRecord,
    ) {
        beforeWrite()
        if (failWrites) {
            throw PlayerProfiles.SaveException(PlayerProfiles.SaveException.Reason.UNAVAILABLE)
        }

        saved = record
        writes++
    }

    override fun quarantine(playerId: UUID) {
        if (failQuarantine) {
            throw PlayerProfiles.SaveException(PlayerProfiles.SaveException.Reason.UNCONFIRMED)
        }

        quarantined = true
    }
}
