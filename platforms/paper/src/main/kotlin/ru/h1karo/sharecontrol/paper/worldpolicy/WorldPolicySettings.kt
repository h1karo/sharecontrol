// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy

import ru.h1karo.sharecontrol.paper.config.WorldPolicySnapshot

/** Publishes a complete snapshot for readers on the server and connection threads. */
internal class WorldPolicySettings {
    @Volatile
    var current: WorldPolicySnapshot = WorldPolicySnapshot.recovery()
}
