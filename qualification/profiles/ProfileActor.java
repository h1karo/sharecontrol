// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package probe;

import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import org.bukkit.potion.*;
import ru.h1karo.sharecontrol.libs.adventure.nbt.*;
import ru.h1karo.sharecontrol.core.context.PlayerMode;

abstract class ProfileActor {
    final UUID owner;
    final java.util.logging.Logger log;
    final ItemStack[] slots = new ItemStack[36];
    PlayerMode mode;
    Player player;
    PersistentDataContainer data;
    Path file;
    boolean online = true;
    long dataReads;

    ProfileActor(UUID owner, PlayerMode mode, java.util.logging.Logger log) {
        this.owner = owner;
        this.mode = mode;
        this.log = log;
    }

    final void prepare(Path directory) throws Exception {
        file = directory.resolve(owner+".dat");
        data = ItemStack.of(Material.DIAMOND).getItemMeta().getPersistentDataContainer();
        if (Files.exists(file)) load();
        PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{PlayerInventory.class},
          (p,m,a) -> switch (m.getName()) {
              case "getItem" -> slots[(Integer)a[0]];
              case "setItem" -> { slots[(Integer)a[0]] = (ItemStack)a[1]; yield null; }
              case "getStorageContents", "getContents" -> slots.clone();
              case "getSize" -> slots.length;
              case "getHeldItemSlot" -> 2;
              case "getMaxStackSize" -> 64;
              default -> throw new AssertionError(m);
          });
        player = (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Player.class},
          (p,m,a) -> switch (m.getName()) {
              case "getUniqueId" -> owner;
              case "getPersistentDataContainer" -> { dataReads++; yield data; }
              case "getInventory" -> inventory;
              case "getGameMode" -> GameMode.valueOf(mode.name());
              case "isConnected", "isOnline" -> online;
              case "isDead" -> false;
              case "getLevel" -> 5;
              case "getExp" -> 0.25f;
              case "getTotalExperience" -> 59;
              case "clearActiveItem" -> null;
              case "getActivePotionEffects" -> List.of(new PotionEffect(PotionEffectType.SPEED,120,1));
              case "saveData" -> { savePlayer(); yield null; }
              default -> throw new AssertionError(m);
          });
    }

    void savePlayer() throws Exception { save(); }

    final void check(boolean ok,String label) {
        if (!ok) throw new AssertionError(label);
        log.info("PROBE OK "+label);
    }

    // Synthetic player file. The server supplies the real PDC and item codecs.
    final void save() throws Exception {
        var values=CompoundBinaryTag.builder();
        for (var key:data.getKeys()) values.putByteArray(key.toString(),data.get(key,PersistentDataType.BYTE_ARRAY));
        var tag=CompoundBinaryTag.builder().put("BukkitValues",values.build());
        for(int i=0;i<slots.length;i++) if(slots[i]!=null) tag.putByteArray("slot"+i,slots[i].serializeAsBytes());
        BinaryTagIO.writer().write(tag.build(),file,BinaryTagIO.Compression.GZIP);
    }

    final void load() throws Exception {
        var tag=BinaryTagIO.reader().read(file,BinaryTagIO.Compression.GZIP);
        var values=tag.getCompound("BukkitValues");
        for(var key:values.keySet()) data.set(NamespacedKey.fromString(key),PersistentDataType.BYTE_ARRAY,values.getByteArray(key));
        for(int i=0;i<slots.length;i++) if(tag.get("slot"+i)!=null) slots[i]=ItemStack.deserializeBytes(tag.getByteArray("slot"+i));
    }
}
