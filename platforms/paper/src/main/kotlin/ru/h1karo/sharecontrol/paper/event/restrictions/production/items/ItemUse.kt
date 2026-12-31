// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.player.PlayerInteractEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.ALLOW
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionGuard
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionGuard.Refused
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionOrigins

/** Applies the ordered block and item checks to held materials outside the placement policy. */
internal class ItemUse(
    private val guard: ProductionGuard,
    private val origins: ProductionOrigins,
) {
    fun applyTo(
        event: PlayerInteractEvent,
        items: List<Material>,
    ) {
        val denied = Event.Result.DENY
        val player = event.player
        val target = event.clickedBlock
        val block = target?.takeIf { event.useInteractedBlock() != denied && !event.bypassesBlock() }
        val actions = block?.activation(event, items).orEmpty()

        if (block != null && actions.isNotEmpty()) {
            try {
                guard.authorizeAndReserve(player, actions)
            } catch (failure: Refused) {
                guard.sendRefusalNotice(player, failure)
                denyBoth(event)
                return
            }

            if (origins.readAndReportFailure(block) != ALLOW) {
                denyBoth(event)
                return
            }
        }

        // Paper still runs block interaction when only item use is denied.
        val fallback = items.map(::itemAction).toSet() - actions
        val silent = actions.isNotEmpty() || (fallback.isNotEmpty() && block?.opensMenu() == true)
        if (event.useItemInHand() != denied) {
            reserveFallbackOrDenyItem(event, player, fallback, silent)
        }

        if (event.useItemInHand() != denied && target != null) {
            val result = origins.readItemTargetAndReportFailure(target, items)
            if (result != ALLOW) {
                event.setUseItemInHand(denied)
            }
        }
    }

    private fun denyBoth(event: PlayerInteractEvent) {
        event.setUseInteractedBlock(Event.Result.DENY)
        event.setUseItemInHand(Event.Result.DENY)
    }

    private fun reserveFallbackOrDenyItem(
        event: PlayerInteractEvent,
        player: Player,
        fallback: Set<ProductionAction>,
        silent: Boolean,
    ) {
        try {
            guard.authorizeAndReserve(player, fallback)
        } catch (failure: Refused) {
            if (!silent) {
                guard.sendRefusalNotice(player, failure)
            }

            event.setUseItemInHand(Event.Result.DENY)
        }
    }
}

private fun PlayerInteractEvent.bypassesBlock(): Boolean {
    val inventory = player.inventory
    val hasItem = !inventory.itemInMainHand.isEmpty || !inventory.itemInOffHand.isEmpty
    return player.isSneaking && hasItem
}
