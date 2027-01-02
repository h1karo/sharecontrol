// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import org.bukkit.Location
import org.bukkit.damage.DamageSource
import org.bukkit.entity.Player
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.event.player.PlayerRespawnEvent.RespawnReason
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileDeathListener
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer.Companion.INITIAL_EXPERIENCE
import ru.h1karo.sharecontrol.paper.event.profiles.proxy
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.ProfileTemporaryItems
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryItemRecovery
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore
import java.util.logging.Logger

internal class ModeRespawn(
    private val profiles: ProfileCoordinator,
    private val settings: PluginSettings,
    private val admission: ProfileAdmission,
    private val logger: Logger,
) {
    fun createListener(): ProfileDeathListener {
        val actions = ProfileActionGuard(profiles, settings)
        val plugin = proxy(Plugin::class.java) { method, _ -> error("Unexpected plugin call: $method") }
        val store = TemporaryItemStore.create(logger = { logger })
        val recovery = TemporaryItemRecovery(profiles, actions, plugin, store)
        val temporary = ProfileTemporaryItems(plugin, store, recovery)
        return ProfileDeathListener(profiles, admission, actions, temporary)
    }

    fun dispatch(player: Player) {
        val spawn = Location(player.world, 0.0, 64.0, 0.0)
        val bedSpawn = false
        val anchorSpawn = false
        val missingRespawnBlock = false
        createListener().onRespawn(
            PlayerPostRespawnEvent(player, spawn, bedSpawn, anchorSpawn, missingRespawnBlock, RespawnReason.DEATH),
        )
    }
}

internal fun ModeFixture.die() {
    val damage = proxy(DamageSource::class.java) { method, _ -> error("Unexpected damage call: $method") }
    val death = PlayerDeathEvent(player, damage, mutableListOf(), 0, null, false)
    events.dispatch(death)
    assertFalse(death.isCancelled)
    assertTrue(death.keepInventory)
    assertTrue(death.keepLevel)
    assertTrue(actor.protectedDeath)
    actor.dead = true
}

internal fun ModeFixture.respawn(reason: RespawnReason = RespawnReason.DEATH) {
    val spawn = Location(player.world, 0.0, 64.0, 0.0)
    events.dispatch(PlayerRespawnEvent(player, spawn, false, false, false, reason))
    if (reason == RespawnReason.DEATH) {
        actor.resetOnRespawn()
        assertEquals(0, actor.experience)
        assertFalse(state().ready)
    }

    events.dispatch(PlayerPostRespawnEvent(player, spawn, false, false, false, reason))
    assertFalse(actor.protectedDeath)
    assertEquals(INITIAL_EXPERIENCE, actor.experience)
    assertEquals(0, actor.inventoryWrites)
}
