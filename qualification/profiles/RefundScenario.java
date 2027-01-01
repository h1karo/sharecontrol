// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package probe;

import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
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
import com.destroystokyo.paper.event.server.ServerTickEndEvent;

final class RefundScenario extends ProfileActor {
    private final JavaPlugin sc;
    private boolean blocked, failedSave, corruptCredit;
    private BedRefundQueue refunds;
    private BedRefundListener listener;
    private org.bukkit.plugin.RegisteredListener registered;

    RefundScenario(JavaPlugin sc, java.util.logging.Logger log) {
        super(new UUID(8, 164), PlayerMode.SURVIVAL, log);
        this.sc = sc;
    }

    @Override void savePlayer() throws Exception {
        if (corruptCredit) Files.write(file, new byte[0]);
        else if (!failedSave) save();
    }

    void run(Path directory, String stage) throws Exception {
        prepare(directory);
        ProfileAccess access = id -> blocked ? new ProfileState.Unavailable(mode) : ProfileState.admitted(mode);
        ProfileActionGuard guard = new ProfileActionGuard(access, () -> ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot.Companion.recovery());
        var files = new PlayerFiles(sc.getServer()::getLevelDirectory);
        refunds = BedRefundQueue.Companion.load(sc,access,guard,files,id -> online && id.equals(owner) ? player : null);
        listener = new BedRefundListener(refunds);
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
        log.info("PROBE synthetic join reconciliation ns="+(System.nanoTime()-start));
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
    private void join() { listener.onJoin(new PlayerJoinEvent(player, Component.empty())); }
    private void tick() { listener.onTickEnd(new ServerTickEndEvent(20,0.0,0L)); }
    private long count() { return Arrays.stream(slots).filter(i -> i!=null && i.getType()==Material.WHITE_BED).mapToInt(ItemStack::getAmount).sum(); }
}
