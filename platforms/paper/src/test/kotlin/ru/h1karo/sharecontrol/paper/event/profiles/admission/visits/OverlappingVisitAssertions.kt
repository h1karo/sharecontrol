// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission.visits

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer

internal fun assertPrepared(
    fixture: ModeFixture,
    target: PlayerMode,
) {
    val transition = checkNotNull(fixture.records.saved?.transition)
    assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)
    assertEquals(target, transition.target)
    assertFalse(fixture.state().ready)
}

internal fun assertCreative(fixture: ModeFixture) {
    assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
    assertNull(fixture.records.saved?.transition)
    assertEquals(ModePlayer.INITIAL_EXPERIENCE, fixture.actor.experience)
    assertEquals(ModePlayer.INITIAL_SLOT, fixture.actor.slot)
    assertEquals(0, fixture.actor.inventoryWrites)
    assertEquals(1, fixture.actor.replies.size)
    assertFalse(fixture.hasScheduledTransition())
}

internal fun assertSurvival(fixture: ModeFixture) {
    assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
    assertNull(fixture.records.saved?.transition)
    assertEquals(1, fixture.actor.inventoryWrites)
    assertFalse(fixture.hasScheduledTransition())
}
