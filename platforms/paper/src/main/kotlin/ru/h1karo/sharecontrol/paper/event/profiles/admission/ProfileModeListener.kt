// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import com.google.inject.Inject
import com.google.inject.Singleton
import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator.TransitionOutcome
import java.util.WeakHashMap

@Singleton
internal class ProfileModeListener
    @Inject
    constructor(
        private val admission: ProfileAdmission,
        private val settings: PluginSettings,
        private val requests: ModeRequests,
    ) : Listener {
        private val decisions = WeakHashMap<PlayerGameModeChangeEvent, ModeRequests.Decision>()

        @EventHandler(priority = EventPriority.LOWEST)
        fun beforeModeChange(event: PlayerGameModeChangeEvent) = requests.observeModeChange(event)

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onModeChange(event: PlayerGameModeChangeEvent) {
            if (!event.isInitialModeAssignment()) {
                decisions[event] = handleModeRequest(event) ?: return
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onModeChangeComplete(event: PlayerGameModeChangeEvent) {
            if (event.isInitialModeAssignment()) {
                if (!event.isCancelled) {
                    // Paper restores the saved mode when this event is cancelled. Its PDC is read later.
                    admission.defer(event.player, event.newGameMode)
                    event.isCancelled = true
                }

                return
            }

            val decision = decisions.remove(event) ?: handleReopened(event) ?: return
            when (decision.outcome) {
                is TransitionOutcome.Started -> completeStarted(event, decision.completion)
                TransitionOutcome.Allowed -> Unit
                is TransitionOutcome.Refusal -> event.isCancelled = true
            }
        }

        private fun handleReopened(event: PlayerGameModeChangeEvent): ModeRequests.Decision? =
            if (event.isCancelled) null else handleModeRequest(event)

        private fun handleModeRequest(event: PlayerGameModeChangeEvent): ModeRequests.Decision? {
            val decision = requests.prepareModeChange(event) ?: return null
            if (decision.outcome is TransitionOutcome.Refusal) {
                event.isCancelled = true
                admission.reportDenial(event.player, decision.outcome)
            }

            return decision
        }

        private fun completeStarted(
            event: PlayerGameModeChangeEvent,
            completion: ModeRequests.Completion,
        ) {
            // Cleanup after the checkpoint can end the visit. The journal still needs settlement.
            val world = event.player.world
            val deniedCreative =
                event.newGameMode == GameMode.CREATIVE && !settings.current.worlds.admitsCreative(world.name)
            if (deniedCreative || requests.worldExceptionExpired(event.player, completion)) {
                event.isCancelled = true
            }

            // Paper commits the mode after the event returns. Login reconciles synchronously after dispatch.
            when (completion) {
                is ModeRequests.Completion.AfterDispatch -> completion.bindToLogin()
                is ModeRequests.Completion.NextTick -> admission.finishNextTick(event.player, completion)
                ModeRequests.Completion.None -> Unit
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onJoin(event: PlayerJoinEvent) = admission.join(event.player)

        @EventHandler(priority = EventPriority.MONITOR)
        fun onQuit(event: PlayerQuitEvent) = admission.quit(event.player)

        @EventHandler(priority = EventPriority.LOWEST)
        fun onChangedWorld(event: PlayerChangedWorldEvent) {
            val player = event.player
            // An earlier listener may already have returned the player to the source world.
            if (event.from.uid != player.world.uid) {
                admission.changedWorld(player)
            }
        }
    }

private fun PlayerGameModeChangeEvent.isInitialModeAssignment(): Boolean =
    cause == PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE && !player.isOnline
