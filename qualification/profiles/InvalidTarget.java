// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.inventory.PlayerInventory;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.core.profiles.*;
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot;
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData;
import ru.h1karo.sharecontrol.paper.access.PaperAccess;
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses;
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeRequests;
import ru.h1karo.sharecontrol.paper.event.profiles.transition.LiveProfile;
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator;
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator.TransitionOutcome;

// Exercise the installed item registry with isolated records and read-only access to the online actor.
final class InvalidTarget implements PlayerProfiles {
    private ProfileRecord saved;
    private int captures;
    private boolean quarantined;
    private boolean spectatorRequested;

    static void verify(Player player, ProfileRecord original, Logger log) {
        var live = new LiveProfile(player);
        var before = live.capture();
        var effects = live.effects();
        var slots = new ArrayList<>(before.getSlots());
        slots.set(slots.size() - 1, new ItemData(new byte[]{1, 2, 3}));
        var invalid = new InventorySnapshot(slots, 4, 6, 0.5f, 92);
        slots.clear();
        if (invalid.getSlots().size() != live.getSize() || effects.isEmpty()) throw new AssertionError("bad fixture");

        new InvalidTarget().request(player, original, invalid, true);
        new InvalidTarget().request(player, original, before, false);
        if (!live.capture().equals(before) || !live.effects().equals(effects)) throw new AssertionError("source changed");
        log.info("PROFILE OK malformed final slot rejected before capture, valid control prepared, source and effects intact");
    }

    private void request(Player player, ProfileRecord original, InventorySnapshot target, boolean malformed) {
        saved = original;
        var actor = observe(player);
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        var profiles = new ProfileCoordinator(this, logger);
        profiles.join(actor);
        if (!profiles.state(actor.getUniqueId()).readyFor(PlayerMode.CREATIVE)) throw new AssertionError("join");

        var inactive = new LinkedHashMap<>(original.getInactive());
        inactive.put(PlayerMode.ADVENTURE, target);
        var prior = new ProfileRecord(original.getActiveMode(), original.getGeneration(), inactive, null, null, List.of());
        if (!prior.isValid()) throw new AssertionError("invalid framing");
        saved = prior;
        var permission = ProfilePermissions.INSTANCE.forMode(PlayerMode.ADVENTURE);
        var access = new PaperAccess((sender, node) -> true, node -> permission);
        var requests = new ModeRequests(profiles, PluginSettingsSnapshot.Companion::recovery, access, new ProfileInventoryUses());
        var event = new PlayerGameModeChangeEvent(actor, GameMode.ADVENTURE, PlayerGameModeChangeEvent.Cause.COMMAND, null);
        var decision = requests.prepareModeChange(event);
        if (malformed) {
            if (decision.getOutcome() != TransitionOutcome.Refusal.QUARANTINED || !quarantined || !spectatorRequested ||
                captures != 0 || saved != prior || !profiles.state(actor.getUniqueId()).getPendingOrQuarantined())
                throw new AssertionError("malformed target touched source or journal");
        } else if (!(decision.getOutcome() instanceof TransitionOutcome.Started) || captures == 0 || quarantined ||
            saved.getTransition().getPhase() != ProfileTransition.Phase.PREPARED ||
            !saved.getTransition().getTargetSnapshot().equals(target)) {
            throw new AssertionError("readable target did not prepare");
        }
    }

    private Player observe(Player player) {
        var loader = getClass().getClassLoader();
        var inventory = (PlayerInventory) Proxy.newProxyInstance(loader, new Class[]{PlayerInventory.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getSize", "getHeldItemSlot" -> method.invoke(player.getInventory(), args);
                case "getContents" -> {
                    captures++;
                    yield player.getInventory().getContents();
                }
                default -> throw new AssertionError(method);
            });
        return (Player) Proxy.newProxyInstance(loader, new Class[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getInventory" -> inventory;
                case "getUniqueId", "getPersistentDataContainer", "getWorld", "getOpenInventory", "getGameMode",
                    "getLevel", "getExp", "getTotalExperience", "getActivePotionEffects", "isDead" -> method.invoke(player, args);
                case "setGameMode" -> {
                    spectatorRequested = args[0] == GameMode.SPECTATOR;
                    yield null;
                }
                case "clearActiveItem" -> null;
                default -> throw new AssertionError(method);
            });
    }

    public Read read(UUID id) { return new Read.Valid(saved); }
    public void write(UUID id, ProfileRecord record) { saved = record; }
    public void quarantine(UUID id) { quarantined = true; }
}
