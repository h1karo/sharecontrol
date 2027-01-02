// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
import ru.h1karo.sharecontrol.paper.event.profiles.TestProfileEvents
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import java.util.UUID
import java.util.logging.Logger

internal class ModeFixture(
    initialMode: GameMode,
    deniedMode: PlayerMode? = null,
    val denied: MutableSet<PlayerMode> = mutableSetOf<PlayerMode>().apply { deniedMode?.let(::add) },
    initialWorld: String = "ordinary",
    private val joinImmediately: Boolean = true,
) {
    private val playerId: UUID = UUID.randomUUID()
    val records = ModeLedger(playerId)
    val events = TestProfileEvents()
    val logger: Logger = Logger.getAnonymousLogger()
    private val others = mutableMapOf<UUID, Player>()
    val profiles = ProfileCoordinator(records, logger)
    val inventoryUses = ProfileInventoryUses()
    private val queue = ArrayDeque<() -> Unit>()
    var actor = ModePlayer(playerId, initialMode, initialWorld, events)
        private set
    val player: Player
        get() = actor.player

    var enabled = true
    val recoveries = mutableListOf<GameMode>()
    val continuations =
        AdmissionContinuations(
            profiles,
            nextTick = queue::addLast,
            registered = { id -> (if (id == playerId) player else others[id])?.takeIf { it.isOnline } },
            enabled = { enabled },
            scheduleRecovery = { recoveries.add(it.gameMode) },
        )

    fun addPlayer(mode: GameMode): ModePlayer {
        val id = UUID.randomUUID()
        val other = ModePlayer(id, mode, "ordinary", events)
        others[id] = other.player
        return other
    }

    fun replacePlayer() {
        actor = ModePlayer(playerId, actor.mode, actor.player.world.name, events)
        actor.online = false
    }

    private val settings by lazy { createSettings() }
    private val access by lazy { createAccess() }
    private val requests by lazy { ModeRequests(profiles, settings, access, inventoryUses) }
    private val admission by lazy {
        ProfileAdmission(profiles, settings, access, modeMessages(), logger, inventoryUses, continuations, requests)
    }
    private val modes by lazy { ProfileModeListener(admission, settings, requests, profiles) }

    fun disable() {
        enabled = false
        requests.cancelLoginsOnDisable()
        continuations.detach()
    }

    fun runCase(scenario: (ModeFixture) -> Unit) {
        events.use {
            continuations.attach()
            try {
                events.register(modes)
                if (joinImmediately) {
                    actor.rejoin()
                }

                scenario(this)
            } finally {
                continuations.detach()
            }
        }
    }

    private var replacement: PluginSettingsSnapshot? = null

    fun restrictCreativeInCurrentWorld() {
        val restricted =
            """
            config-version: 1
            defaults:
              creative-admission: false
            worlds: {}
            """.trimIndent()
        replacement = PluginConfigurationReader().read(restricted)
    }

    fun restoreWorldPolicy() {
        replacement = null
    }

    private fun createSettings(): PluginSettings =
        object : PluginSettings {
            override val current: PluginSettingsSnapshot
                get() = replacement ?: original

            private val original =
                PluginConfigurationReader().read(
                    """
                    config-version: 1
                    defaults:
                      creative-admission: true
                    worlds:
                      restricted:
                        creative-admission: false
                    """.trimIndent(),
                )
        }

    private fun createAccess(): PaperAccess {
        val permissions = PlayerMode.entries.map(ProfilePermissions::forMode).associateBy { it.node }
        return PaperAccess(
            PermissionProvider { _, node -> denied.none { ProfilePermissions.forMode(it).node == node } },
            permissions::get,
        )
    }

    fun runNextTick() {
        queue.removeFirst().invoke()
    }

    fun resetOnRespawn() {
        profiles.beginRespawn(player)
        actor.resetOnRespawn()
    }

    fun registerDeathListener() {
        events.register(ModeRespawn(profiles, settings, admission, logger).createListener())
    }

    fun postDeathRespawn(subject: Player = player) {
        ModeRespawn(profiles, settings, admission, logger).dispatch(subject)
    }

    fun completeRespawn() {
        profiles.completeRespawn(player)
        admission.resume(player)
    }

    fun hasScheduledTransition(): Boolean = queue.isNotEmpty()

    fun state(): ProfileState = profiles.state(playerId)
}
