// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

sealed class ProfileState {
    abstract val activeMode: ProfileMode?

    data class Playable(
        override val activeMode: ProfileMode,
    ) : ProfileState() {
        init {
            require(activeMode != ProfileMode.SPECTATOR)
        }
    }

    data object Spectator : ProfileState() {
        override val activeMode = ProfileMode.SPECTATOR
    }

    data class Unavailable(
        override val activeMode: ProfileMode?,
    ) : ProfileState()

    val playableMode: ProfileMode?
        get() = (this as? Playable)?.activeMode

    val ready: Boolean
        get() = this is Playable

    val admittedSpectator: Boolean
        get() = this is Spectator

    val pendingOrQuarantined: Boolean
        get() = this is Unavailable

    fun readyFor(mode: ProfileMode): Boolean = playableMode == mode

    companion object {
        @JvmStatic
        fun admitted(mode: ProfileMode): ProfileState = if (mode == ProfileMode.SPECTATOR) Spectator else Playable(mode)
    }
}
