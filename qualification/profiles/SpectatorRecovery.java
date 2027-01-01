// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package probe;

import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import ru.h1karo.sharecontrol.paper.storage.profiles.*;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator;

final class SpectatorRecovery extends ProfileActor {
    SpectatorRecovery(java.util.logging.Logger log) {
        super(new UUID(8, 165), PlayerMode.SPECTATOR, log);
    }

    void run(Path directory, String stage, JavaPlugin sc) throws Exception {
        slots[2] = ItemStack.of(Material.DIAMOND,7);
        prepare(directory);
        var key = new NamespacedKey(sc,"player_profiles");
        var marker = new NamespacedKey(sc,"profiles_quarantine");
        byte[] before = data.get(key,PersistentDataType.BYTE_ARRAY);
        Server server = (Server) Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Server.class},
            (p,m,a) -> switch (m.getName()) {
                case "getPlayer" -> player;
                case "getLevelDirectory" -> Bukkit.getServer().getLevelDirectory();
                default -> throw new AssertionError(m);
            });
        var files = new PlayerFiles(server::getLevelDirectory);
        var coordinator = new ProfileCoordinator(PaperPlayerProfiles.create(sc,server,files),log);
        coordinator.join(player);
        check(coordinator.state(owner).getPendingOrQuarantined() && data.has(marker),"Spectator quarantined");
        byte[] bytes=data.get(key,PersistentDataType.BYTE_ARRAY);
        var decoded=(PlayerProfileCodec.DecodeResult.Decoded)PlayerProfileCodec.INSTANCE.decode(bytes);
        var record=decoded.getRecord();
        var stored=record.getQuarantine();
        check(stored.getTotalExperience()==59 && record.getQuarantineEffects().size()==1,"Spectator XP and effect");
        check(ItemStack.deserializeBytes(stored.getSlots().get(2).bytes()).equals(slots[2]) &&
            slots[2].getAmount()==7 && slots[2].getType()==Material.DIAMOND,"Spectator seven diamonds intact");
        if (!stage.equals("hold")) check(Arrays.equals(before,bytes),"Spectator unchanged on restart");
    }
}
