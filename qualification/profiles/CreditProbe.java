// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package probe;

import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import org.bukkit.potion.*;
import ru.h1karo.sharecontrol.paper.storage.profiles.*;
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles;
import org.bukkit.plugin.java.JavaPlugin;
import net.kyori.adventure.text.Component;
import ru.h1karo.sharecontrol.libs.adventure.nbt.*;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess;
import ru.h1karo.sharecontrol.core.profiles.ProfileState;
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundListener;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundQueue;
import ru.h1karo.sharecontrol.paper.blocks.placement.BlockPlacementListener;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard;
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;

public final class CreditProbe extends JavaPlugin {
    private UUID owner = new UUID(8, 164);
    private final ItemStack[] slots = new ItemStack[36];
    private final String stage = System.getProperty("probe.stage");
    private PersistentDataContainer data;
    private Path file;
    private boolean online = true, blocked, failedSave, corruptCredit;
    private long dataReads;
    private PlayerMode mode = PlayerMode.SURVIVAL;
    private Player player;
    private BedRefundQueue refunds;
    private BedRefundListener listener;
    private org.bukkit.plugin.RegisteredListener registered;
    private JavaPlugin sc;

    public void onEnable() {
        Bukkit.getScheduler().runTask(this, () -> {
            try {
                check(Bukkit.getVersion().startsWith("26.3-" + System.getenv("PAPER_BUILD") + "-"), Bukkit.getVersion());
                sc = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
                check(sc != null && sc.isEnabled(), "ShareControl enabled");
                checkStackAdapter();
                file = Files.createDirectories(Bukkit.getServer().getLevelDirectory().resolve("players/data")).resolve(owner+".dat");
                data = ItemStack.of(Material.DIAMOND).getItemMeta().getPersistentDataContainer();
                if (Files.exists(file)) load();
                setup();
                var listeners=PlayerJoinEvent.getHandlerList().getRegisteredListeners();
                var matches=Arrays.stream(listeners).filter(l -> l.getPlugin()==sc && l.getListener() instanceof BedRefundListener).toList();
                check(matches.size()==1,"one live ShareControl refund listener");
                registered = matches.getFirst();
                check(Bukkit.getServer().getLevelDirectory().getFileName().toString().equals("profile-refunds"),"custom level name");
                switch (stage) {
                    case "hold" -> hold();
                    case "credit" -> credit();
                    case "reload" -> reload();
                    default -> throw new AssertionError(stage);
                }
                refunds.close();
                save();
                spectator();
                check(Bukkit.getWorlds().stream().allMatch(w -> w.getEntitiesByClass(Item.class).isEmpty()), "no world items");
                getLogger().info("PROBE PASS "+stage);
            } catch (Throwable problem) {
                problem.printStackTrace();
            } finally {
                Bukkit.shutdown();
            }
        });
    }

    // Exercise only the three runtime dependencies used by PaperPlacementItemChecks.
    private void checkStackAdapter() throws ReflectiveOperationException {
        var stack = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
        var unwrap = stack.getMethod("unwrap", ItemStack.class);
        var item = unwrap.getReturnType().getMethod("getItem");
        var block = Class.forName("net.minecraft.world.item.BlockItem");
        for (var material : List.of(Material.WHITE_BED, Material.DIAMOND)) {
            var value = item.invoke(unwrap.invoke(null, ItemStack.of(material)));
            check(block.isInstance(value) == (material == Material.WHITE_BED),
                "CraftItemStack.unwrap / getItem / BlockItem " + material);
        }
    }

    private void setup() {
        PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(getClassLoader(), new Class[]{PlayerInventory.class},
          (p,m,a) -> switch (m.getName()) {
              case "getItem" -> slots[(Integer)a[0]];
              case "setItem" -> { slots[(Integer)a[0]] = (ItemStack)a[1]; yield null; }
              case "getStorageContents", "getContents" -> slots.clone();
              case "getSize" -> slots.length;
              case "getHeldItemSlot" -> 2;
              case "getMaxStackSize" -> 64;
              default -> throw new AssertionError(m);
          });
        player = (Player) Proxy.newProxyInstance(getClassLoader(), new Class[]{Player.class},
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
              case "saveData" -> {
                  if (corruptCredit) Files.write(file, new byte[0]);
                  else if (!failedSave) save();
                  yield null;
              }
              default -> throw new AssertionError(m);
          });
        ProfileAccess access = id -> new ProfileState(mode,!blocked,blocked);
        ProfileActionGuard guard = new ProfileActionGuard(access, () -> ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot.Companion.recovery());
        var files = new PlayerFiles(sc.getServer()::getLevelDirectory);
        refunds = BedRefundQueue.Companion.load(sc,access,guard,files,id -> online && id.equals(owner) ? player : null);
        listener = new BedRefundListener(refunds);
    }

    private PendingBedRefund debt(int id) {
        return new PendingBedRefund(new UUID(164,id),owner,id,PlayerMode.SURVIVAL,
            new ItemData(ItemStack.of(Material.WHITE_BED).serializeAsBytes()));
    }

    private void hold() throws Exception {
        Arrays.setAll(slots, i -> ItemStack.of(Material.STONE,64));
        Files.writeString(sc.getDataFolder().toPath().resolve("bed-rollbacks"), "blocked directory");
        Files.writeString(sc.getDataFolder().toPath().resolve("bed-refunds"), "legacy blocked");
        checkDebitAndRetry();
        holdFullProfile();
        publishAfterQuit();
    }

    private void checkDebitAndRetry() throws Exception {
        var oversized=new PendingBedRefund(new UUID(164,8),owner,8,PlayerMode.SURVIVAL,new ItemData(new byte[2097153]));
        try {
            refunds.record(player, oversized);
            throw new AssertionError("oversized debit accepted");
        } catch (SaveBedRefund.DebitFailure expected) {
            check(expected.getCause() != null && data.getKeys().isEmpty(), "oversized debit rejected without blocking next record");
        }
        slots[7]=null;
        refunds.record(player,debt(7));
        failedSave=true;
        refunds.enqueue(debt(7));
        check(count()==0 && data.getKeys().size()==2,"live checkpoint failure holds credit");
        failedSave=false;
        tick();
        check(count()==1 && slots[7]!=null && data.getKeys().isEmpty(),"retry saves debit and pays on next cycle without rejoin");
        tick();
        check(count()==1,"retry paid only once");
        slots[7]=ItemStack.of(Material.STONE,64);
        save();
    }

    private void holdFullProfile() throws Exception {
        refunds.record(player,debt(1));
        mode = PlayerMode.ADVENTURE;
        refunds.enqueue(debt(1));
        verifySavedRollback(1);
        check(data.getKeys().size()==2,"debit and due");
        mode = PlayerMode.SURVIVAL;
        tick();
        check(count()==0,"full profile");
        refunds.record(player,debt(2));
        refunds.committed(debt(2));
        check(data.getKeys().size()==2, "committed placement cleared");
        check(Files.isRegularFile(sc.getDataFolder().toPath().resolve("bed-rollbacks")), "directory still blocked before quit");
    }

    private void publishAfterQuit() throws Exception {
        refunds.record(player, debt(3));
        refunds.record(player, debt(5));
        refunds.record(player, debt(6));
        data.set(conflict(),PersistentDataType.BYTE_ARRAY,new byte[]{9,8,7});
        save();
        online = false;
        var placements = Arrays.stream(BlockPlaceEvent.getHandlerList().getRegisteredListeners())
            .filter(handler -> handler.getPlugin() == sc)
            .map(handler -> handler.getListener())
            .filter(BlockPlacementListener.class::isInstance)
            .distinct().count();
        check(placements == 1 && Bukkit.getPlayer(owner) == null, "one installed placement listener, owner offline");
        publishOffline(refunds);
    }

    // Drive the placement port with controlled recipients. BedProbe exercises the installed placement path.
    private void publishOffline(SaveBedRefund port) {
        var world = Bukkit.getWorld(NamespacedKey.minecraft("overworld")).getPersistentDataContainer();
        var placed = new NamespacedKey(sc, "bed_refund_placed_" + debt(6).getId());
        check(!world.has(placed) && !hasRollback(3), "no proof before offline settlement");
        port.committed(debt(6));
        check(world.has(placed, PersistentDataType.BYTE_ARRAY) && !hasRollback(6), "offline placement proof only");
        var original = debt(3);
        port.enqueue(original);
        check(hasRollback(3), "quit before rollback");
        var key = new NamespacedKey(sc, "bed_refund_rollback_" + original.getId());
        var before = world.get(key, PersistentDataType.BYTE_ARRAY);
        try {
            port.enqueue(new PendingBedRefund(original.getId(), owner, 8, PlayerMode.ADVENTURE, original.getItem()));
            throw new AssertionError("different debt replaced offline rollback");
        } catch (SaveBedRefund.Conflict expected) {
            check(Arrays.equals(before, world.get(key, PersistentDataType.BYTE_ARRAY)), "conflict preserves offline debt");
        }
        port.enqueue(original);
        port.enqueue(debt(4));
        check(hasRollback(4), "external rollback without debit");
        port.enqueue(debt(5));
        check(hasRollback(5), "rollback with conflicting due evidence");
    }

    private void verifySavedRollback(int id) throws Exception {
        var debit = new NamespacedKey(sc, "bed_refund_debit_" + debt(id).getId());
        var due = new NamespacedKey(sc, "bed_refund_due_" + debt(id).getId());
        var bytes = data.get(debit, PersistentDataType.BYTE_ARRAY);
        var saved = BinaryTagIO.reader().read(file, BinaryTagIO.Compression.GZIP).getCompound("BukkitValues");
        check(Files.isRegularFile(sc.getDataFolder().toPath().resolve("bed-rollbacks")) &&
            bytes != null && bytes.length > 0 && Arrays.equals(bytes, data.get(due, PersistentDataType.BYTE_ARRAY)) &&
            Arrays.equals(bytes, saved.getByteArray(debit.toString())) && Arrays.equals(bytes, saved.getByteArray(due.toString())),
            "rollback persisted without queue directory");
    }

    private boolean hasRollback(int id) {
        var world = Bukkit.getWorld(NamespacedKey.minecraft("overworld")).getPersistentDataContainer();
        return world.has(new NamespacedKey(sc, "bed_refund_rollback_" + debt(id).getId()), PersistentDataType.BYTE_ARRAY);
    }

    private void credit() throws Exception {
        check(data.getKeys().size()==6, "six saved markers");
        mode=PlayerMode.SURVIVAL;
        reconcilePlacement();
        checkIneligibleProfiles();
        checkPrimaryRequired();
        checkDiagnosticAfterRollback();
        verifyDeliveryAndSuspension();
    }

    private void reconcilePlacement() throws Exception {
        var placed=new NamespacedKey(sc,"bed_refund_placed_"+debt(6).getId());
        var debit=new NamespacedKey(sc,"bed_refund_debit_"+debt(6).getId());
        var primary=Bukkit.getWorld(NamespacedKey.minecraft("overworld")).getPersistentDataContainer();
        var original=primary.get(placed,PersistentDataType.BYTE_ARRAY);
        check(original!=null && Arrays.equals(original,data.get(debit,PersistentDataType.BYTE_ARRAY)),"matched placed proof before login");
        failedSave=true;
        long start = System.nanoTime();
        join();
        getLogger().info("PROBE synthetic join reconciliation ns="+(System.nanoTime()-start));
        check(Arrays.equals(original,primary.get(placed,PersistentDataType.BYTE_ARRAY)) &&
            Arrays.equals(original,data.get(debit,PersistentDataType.BYTE_ARRAY)) && count()==0,"failed retirement retains both proofs");
        data=ItemStack.of(Material.DIAMOND).getItemMeta().getPersistentDataContainer();
        load();
        check(Arrays.equals(original,data.get(debit,PersistentDataType.BYTE_ARRAY)),"reloaded primary debit after save failure");
        failedSave=false;
        registered.callEvent(new PlayerJoinEvent(player, Component.empty()));
        check(!primary.has(placed) && !data.has(debit),"placed proof retired after confirmed save");
        data=ItemStack.of(Material.DIAMOND).getItemMeta().getPersistentDataContainer();
        load();
        check(!data.has(debit) && !primary.has(placed),"placed debit absent in file before further credit");
        join();
        check(count()==0,"full profile during missing debit diagnosis");
    }

    private void checkIneligibleProfiles() {
        for (int i=1;i<=5;i++) slots[i]=null;
        mode=PlayerMode.ADVENTURE;
        tick();
        check(count()==0,"different active profile");
        check(!data.has(new NamespacedKey(sc,"bed_refund_debit_"+debt(6).getId())), "placed debit retired after quit");
        mode=PlayerMode.SURVIVAL;
        blocked=true;
        tick();
        check(count()==0,"quarantined");
        blocked=false;
    }

    private void verifyDeliveryAndSuspension() throws Exception {
        failedSave=true;
        tick();
        check(count()==0,"failed credit checkpoint reverted");
        failedSave=false;
        tick();
        check(count()==2 && paid(1) && paid(3) && slots[4]==null,"two verified credits only");
        verifyLastSave();
        tick();
        check(count()==2,"retry idempotent");
        check(data.getKeys().size()==2 && conflictPreserved(),"paid debits retired and conflict preserved");
        long readsAfterSuspension = dataReads;
        for (int i=0; i<1000; i++) tick();
        check(dataReads==readsAfterSuspension,"no repeated player PDC reads for suspended refunds");
    }

    private boolean paid(int slot) {
        return ItemStack.of(Material.WHITE_BED).equals(slots[slot]);
    }

    private void verifyLastSave() throws Exception {
        var saved = BinaryTagIO.reader().read(file, BinaryTagIO.Compression.GZIP);
        var values = saved.getCompound("BukkitValues");
        int receipts = 0;
        for (int id : List.of(1, 3)) {
            var key = new NamespacedKey(sc, "bed_refund_receipt_" + debt(id).getId());
            if (!ItemStack.deserializeBytes(saved.getByteArray("slot" + id)).equals(slots[id])) {
                throw new AssertionError("saved bed differs from slot " + id);
            }
            if (values.get(key.toString()) != null) {
                receipts++;
                if (!Arrays.equals(values.getByteArray(key.toString()), new byte[]{1, 1, (byte) id})) {
                    throw new AssertionError("wrong receipt for " + id);
                }
            }
        }
        if (receipts != 1) throw new AssertionError("expected only the last checkpoint receipt");
    }

    private void checkPrimaryRequired() throws Exception {
        Path backup = file.resolveSibling(owner + ".dat_old");
        byte[] original = Files.readAllBytes(file);
        Files.move(file, backup);
        try {
            tick();
            check(count() == 0 && Files.notExists(file), "backup alone cannot authorize credit");
            Files.writeString(file, "broken");
            tick();
            check(count() == 0 && Files.readString(file).equals("broken"), "failed primary cannot authorize credit");
            check(Arrays.equals(original, Files.readAllBytes(backup)), "backup preserved");
        } finally {
            Files.move(backup, file, StandardCopyOption.REPLACE_EXISTING);
        }
        // Two failed checks suspend delivery until login. Reopen retries without paying yet.
        blocked = true;
        join();
        blocked = false;
    }

    private void checkDiagnosticAfterRollback() throws Exception {
        byte[] original = Files.readAllBytes(file);
        var observations = new ArrayList<Boolean>();
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord record) {
                if (record.getThrown() instanceof java.io.IOException) {
                    boolean receipt = data.getKeys().stream().anyMatch(k -> k.getKey().startsWith("bed_refund_receipt_"));
                    observations.add(count() == 0 && !receipt);
                }
            }
            public void flush() {}
            public void close() {}
        };
        sc.getLogger().addHandler(handler);
        try {
            corruptCredit = true;
            tick();
            check(Files.size(file) == 0, "credit save interrupted after slot mutation");
            check(!observations.isEmpty() && !observations.contains(false), "logger sees restored slot and receipt");
        } finally {
            sc.getLogger().removeHandler(handler);
            corruptCredit = false;
            Files.write(file, original);
        }
        blocked = true;
        join();
        blocked = false;
    }

    private void reload() throws Exception {
        join();
        tick();
        check(count()==2 && paid(1) && paid(3) && data.getKeys().size()==2 && conflictPreserved(),"restart after credit");
        Path root=sc.getDataFolder().toPath();
        check(Files.readString(root.resolve("bed-refunds")).equals("legacy blocked"), "legacy preserved");
        var world = Bukkit.getWorld(NamespacedKey.minecraft("overworld")).getPersistentDataContainer();
        check(world.has(new NamespacedKey(sc,"bed_refund_rollback_"+debt(4).getId())), "unproven rollback retained");
        check(!world.has(new NamespacedKey(sc,"bed_refund_rollback_"+debt(3).getId())), "paid rollback retired");
    }

    private NamespacedKey conflict() { return new NamespacedKey(sc,"bed_refund_due_"+debt(5).getId()); }
    private boolean conflictPreserved() {
        return Arrays.equals(data.get(conflict(),PersistentDataType.BYTE_ARRAY),new byte[]{9,8,7});
    }

    private void spectator() throws Exception {
        owner = new UUID(8,165);
        file = file.resolveSibling(owner+".dat");
        mode = PlayerMode.SPECTATOR;
        Arrays.fill(slots,null);
        slots[2] = ItemStack.of(Material.DIAMOND,7);
        data = ItemStack.of(Material.DIAMOND).getItemMeta().getPersistentDataContainer();
        if (Files.exists(file)) load();
        var key = new NamespacedKey(sc,"player_profiles");
        var marker = new NamespacedKey(sc,"profiles_quarantine");
        byte[] before = data.get(key,PersistentDataType.BYTE_ARRAY);
        Server server = (Server) Proxy.newProxyInstance(getClassLoader(),new Class[]{Server.class},
            (p,m,a) -> switch (m.getName()) {
                case "getPlayer" -> player;
                case "getLevelDirectory" -> Bukkit.getServer().getLevelDirectory();
                default -> throw new AssertionError(m);
            });
        var files = new PlayerFiles(server::getLevelDirectory);
        var coordinator = new ProfileCoordinator(PaperPlayerProfiles.create(sc,server,files),getLogger());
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

    private void join() { listener.onJoin(new PlayerJoinEvent(player, Component.empty())); }
    private void tick() { listener.onTickEnd(new ServerTickEndEvent(20,0.0,0L)); }
    private long count() { return Arrays.stream(slots).filter(i -> i!=null && i.getType()==Material.WHITE_BED).mapToInt(ItemStack::getAmount).sum(); }
    private void check(boolean ok,String label) {
        if (!ok) throw new AssertionError(label);
        getLogger().info("PROBE OK "+label);
    }

    // Synthetic player file. The server supplies the real PDC and item codecs.
    private void save() throws Exception {
        var values=CompoundBinaryTag.builder();
        for (var key:data.getKeys()) values.putByteArray(key.toString(),data.get(key,PersistentDataType.BYTE_ARRAY));
        var tag=CompoundBinaryTag.builder().put("BukkitValues",values.build());
        for(int i=0;i<slots.length;i++) if(slots[i]!=null) tag.putByteArray("slot"+i,slots[i].serializeAsBytes());
        BinaryTagIO.writer().write(tag.build(),file,BinaryTagIO.Compression.GZIP);
    }

    private void load() throws Exception {
        var tag=BinaryTagIO.reader().read(file,BinaryTagIO.Compression.GZIP);
        var values=tag.getCompound("BukkitValues");
        for(var key:values.keySet()) data.set(NamespacedKey.fromString(key),PersistentDataType.BYTE_ARRAY,values.getByteArray(key));
        for(int i=0;i<slots.length;i++) if(tag.get("slot"+i)!=null) slots[i]=ItemStack.deserializeBytes(tag.getByteArray("slot"+i));
    }
}
