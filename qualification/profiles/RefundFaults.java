// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package probe;

import java.nio.file.*;
import java.util.*;
import kotlin.jvm.functions.Function1;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.libs.adventure.nbt.*;
import ru.h1karo.sharecontrol.core.context.PlayerMode;
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess;
import ru.h1karo.sharecontrol.core.profiles.ProfileState;
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundRecordCodec;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundQueue;
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundRecipients;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard;

final class RefundFaults extends ProfileActor {
    private final JavaPlugin sc;
    private boolean blocked, failedSave;
    private enum Fault { BEFORE, AFTER, SILENT }
    private Fault saveFault;
    private Runnable beforeSave;
    private AfterSave afterSave;
    private interface AfterSave { void run() throws Exception; }
    private boolean duringCredit;
    private BedRefundQueue refunds;
    private PlayerFiles files;

    RefundFaults(JavaPlugin sc, java.util.logging.Logger log) {
        super(new UUID(8, 166), PlayerMode.SURVIVAL, log);
        this.sc = sc;
    }

    @Override void savePlayer() throws Exception {
        if (beforeSave != null) {
            var callback = beforeSave;
            beforeSave = null;
            callback.run();
        }
        if (saveFault != null && duringCredit == (count() > 0)) {
            var fault = saveFault;
            saveFault = null;
            tick();
            if (fault == Fault.SILENT) return;
            if (fault == Fault.AFTER) save();
            throw new IllegalStateException("interrupted save " + fault);
        }
        if (!failedSave) save();
        if (afterSave != null) {
            var callback = afterSave;
            afterSave = null;
            callback.run();
        }
    }

    void run(Path directory) throws Exception {
        var level = Files.createTempDirectory(directory, "refund-faults-");
        files = new PlayerFiles(() -> level);
        prepare(Files.createDirectories(level.resolve("players/data")));
        Arrays.setAll(slots, i -> ItemStack.of(Material.STONE, 64));
        var world = emptyContainer();
        refunds = queue(world);
        checkRecoveryBoundaries(world);
        checkWorldConfirmation();
        checkReplacedRollback();
        checkPublicationReadFailure();
        for (boolean variant : List.of(false, true)) {
            checkConfirmedRollback(variant);
            slots[7] = null;
            save();
            checkSplitEvidence(level, variant);
            slots[7] = null;
            save();
        }
        for (String marker : List.of("debit", "due", "legacy")) {
            for (boolean live : List.of(false, true)) {
                checkIncompleteConfirmation(live, marker);
                slots[7] = null;
                save();
            }
        }
        checkPublicationFaults();
        refunds.close();
    }

    private void checkConfirmedRollback(boolean dueFault) throws Exception {
        var world = emptyContainer();
        var rollback = key("rollback");
        var queue = queue(interruptMarker(world, rollback, Fault.AFTER));
        var refund = debt(7);
        queue.record(player, refund);
        save();
        var level = Bukkit.getWorlds().getFirst();
        var foot = level.getBlockAt(4, 95, 4);
        var head = level.getBlockAt(5, 95, 4);
        var chunk = foot.getChunk();
        var original = data;
        check(!chunk.getPluginChunkTickets().contains(sc), "unreserved rollback lane");
        try (var pending = new PendingBlockChanges(sc, ignored -> false)) {
            pending.reserve(List.of(foot, head), () -> {
                try {
                    queue.enqueue(refund);
                    return true;
                } catch (SaveBedRefund.PublicationFailure failure) {
                    check(failure.getCause() instanceof IllegalStateException, "typed interrupted publication");
                    return false;
                }
            });
            online = false;
            pending.settle();
            var bytes = BedRefundRecordCodec.INSTANCE.encode(refund);
            check(pending.contains(foot) && pending.contains(head) && chunk.getPluginChunkTickets().contains(sc)
                && Arrays.equals(bytes, world.get(rollback, PersistentDataType.BYTE_ARRAY)),
                "unconfirmed write retains both positions and ticket");
            online = true;
            if (dueFault) {
                data = interruptMarker(original, key("due"), Fault.BEFORE);
            } else {
                beforeSave = () -> {
                    queue.retry();
                    queue.recover(player);
                    check(count() == 0 && world.has(rollback), "no reentrant credit during publication");
                    throw new IllegalStateException("checkpoint after matching rollback");
                };
            }
            pending.settle();
            log.info("Matching rollback dueFault=" + dueFault + " reserved=" + pending.contains(foot)
                + " ticket=" + chunk.getPluginChunkTickets().contains(sc) + " credits=" + count());
            check(!pending.contains(foot) && !pending.contains(head) && !chunk.getPluginChunkTickets().contains(sc)
                && Arrays.equals(bytes, world.get(rollback, PersistentDataType.BYTE_ARRAY)) && count() == 0,
                "confirmed rollback releases positions and ticket despite checkpoint failure");
            data = original;
            beforeSave = () -> { throw new IllegalStateException("retry checkpoint"); };
            queue.retry();
            check(beforeSave == null && count() == 0 && data.has(key("due")), "debt retries checkpoint once");
            queue.enqueue(refund);
            queue.retry();
            queue.retry();
            check(count() == 0 && world.has(rollback), "same debt stays suspended until login");
            data = emptyContainer();
            load();
            check(data.has(key("debit")) && !data.has(key("due")), "login restores only saved debit");
            queue.recover(player);
            queue.retry();
            check(paid(7) && count() == 1 && world.isEmpty() && data.isEmpty(), "one payment after resumed checkpoint");
            verifySavedCredit(refund, "saved credit and receipt after checkpoint recovery");
        } finally {
            queue.close();
            online = true;
            beforeSave = null;
        }
    }

    private void checkSplitEvidence(Path level, boolean liveReceipt) throws Exception {
        var refund = debt(7);
        var receipt = key("receipt");
        var matching = new byte[]{1, 1, 7};
        var alternate = Files.createTempDirectory(level, "alternate-");
        var otherFile = Files.createDirectories(alternate.resolve("players/data")).resolve(file.getFileName());
        // The second primary can satisfy the receipt check alone, but has no debit.
        if (liveReceipt) data.set(receipt, PersistentDataType.BYTE_ARRAY, matching);
        save();
        Files.copy(file, otherFile);
        data.remove(receipt);
        var versions = new ArrayDeque<Path>();
        var ineligible = new java.util.concurrent.atomic.AtomicBoolean();
        files = new PlayerFiles(() -> {
            if (ineligible.get()) throw new AssertionError("read before profile or capacity check");
            return versions.isEmpty() ? level : versions.remove();
        });
        var world = emptyContainer();
        var queue = queue(world);
        queue.record(player, refund);
        save();
        online = false;
        queue.enqueue(refund);
        online = true;
        data.set(receipt, PersistentDataType.BYTE_ARRAY, new byte[]{1, 1, 6});
        save();
        if (liveReceipt) {
            data.set(receipt, PersistentDataType.BYTE_ARRAY, matching);
            slots[7] = ItemStack.of(Material.WHITE_BED);
        } else {
            data.remove(receipt);
        }
        var original = Files.readAllBytes(file);
        ineligible.set(true);
        blocked = true;
        queue.retry();
        blocked = false;
        if (!liveReceipt) {
            slots[7] = ItemStack.of(Material.STONE, 64);
            queue.retry();
            slots[7] = null;
        }
        ineligible.set(false);
        versions.addAll(List.of(level, alternate));
        beforeSave = versions::clear;
        queue.retry();
        log.info("Split evidence liveReceipt=" + liveReceipt + " credits=" + count()
            + " rollback=" + world.has(key("rollback")) + " debit=" + data.has(key("debit")));
        check(count() == (liveReceipt ? 1 : 0) && data.has(key("debit")) && world.has(key("rollback"))
            && data.has(receipt) == liveReceipt && Arrays.equals(original, Files.readAllBytes(file)),
            "conflicting primary retains debt and inventory, live receipt " + liveReceipt);
        versions.clear();
        beforeSave = null;
        save();
        queue.retry();
        queue.retry();
        check(paid(7) && count() == 1 && world.isEmpty() && data.isEmpty(), "one coherent payment " + liveReceipt);
        verifySavedCredit(refund, "saved credit and receipt after coherent evidence");
        queue.close();
    }

    private void checkPublicationReadFailure() throws Exception {
        var world = emptyContainer();
        var refund = debt(7);
        var queue = queue(world);
        queue.record(player, refund);
        var bytes = BedRefundRecordCodec.INSTANCE.encode(refund);
        world.set(key("rollback"), PersistentDataType.BYTE_ARRAY, bytes);
        data.set(key("due"), PersistentDataType.BYTE_ARRAY, new byte[]{9});
        Files.write(file, new byte[]{1, 2, 3});
        var warnings = new ArrayList<java.util.logging.LogRecord>();
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord record) {
                if (record.getMessage().contains(owner.toString()) && record.getThrown() instanceof java.io.IOException)
                    warnings.add(record);
            }
            public void close() {}
            public void flush() {}
        };
        sc.getLogger().addHandler(handler);
        try {
            queue.enqueue(refund);
            check(!warnings.isEmpty(), "publication retains primary read failure");
            queue.retry();
            queue.retry();
            queue.recover(player);
            check(warnings.size() == 1 && count() == 0 && Arrays.equals(bytes,
                world.get(key("rollback"), PersistentDataType.BYTE_ARRAY)),
                "one primary IOException despite conflicting live due at publication");
        } finally {
            sc.getLogger().removeHandler(handler);
            queue.close();
            data = emptyContainer();
            save();
        }
    }

    private void checkIncompleteConfirmation(boolean liveReceipt, String marker) throws Exception {
        var refund = debt(7);
        var world = emptyContainer();
        var queue = queue(world);
        queue.record(player, refund);
        save();
        online = false;
        queue.enqueue(refund);
        online = true;
        if (liveReceipt) {
            data.set(key("receipt"), PersistentDataType.BYTE_ARRAY, new byte[]{1, 1, 7});
            slots[7] = ItemStack.of(Material.WHITE_BED);
        }
        var context = marker + " liveReceipt=" + liveReceipt;
        var complete = file.resolveSibling("complete-" + UUID.randomUUID() + ".dat");
        afterSave = () -> interruptConfirmation(complete, marker, refund);
        queue.retry();
        verifySavedCredit(refund, "incomplete primary still contains item and receipt " + context);
        var repeated = emptyContainer();
        var other = queue(repeated, id -> null);
        other.enqueue(refund);
        other.close();
        log.info("Confirmation " + context + " credits=" + count() + " rollback=" + world.has(key("rollback"))
            + " debit=" + data.has(key("debit")) + " repeatRollback=" + repeated.has(key("rollback")));
        check(world.has(key("rollback")) && data.has(key("debit")) && repeated.has(key("rollback"))
            && count() == (liveReceipt ? 1 : 0) && data.has(key("receipt")) == liveReceipt,
            "incomplete confirmation preserves rollback and prior slot " + context);
        Files.move(complete, file, StandardCopyOption.REPLACE_EXISTING);
        queue.retry();
        queue.retry();
        check(paid(7) && count() == 1 && world.isEmpty() && data.isEmpty(), "one payment after repair " + context);
        verifySavedCredit(refund, "saved credit and receipt after primary repair " + context);
        queue.close();
        checkPaidExternalRepeat(refund, context);
    }

    private void checkPaidExternalRepeat(PendingBedRefund refund, String context) throws Exception {
        var primary = Files.readAllBytes(file);
        var saved = BinaryTagIO.reader().read(file, BinaryTagIO.Compression.GZIP).getCompound("BukkitValues");
        var legacy = new NamespacedKey(sc, "bed_refund_" + refund.getId());
        check(Arrays.equals(saved.getByteArray(key("debit").toString()), BedRefundRecordCodec.INSTANCE.encode(refund))
            && Arrays.equals(saved.getByteArray(key("receipt").toString()), new byte[]{1, 1, 7})
            && saved.get(key("due").toString()) == null && saved.get(legacy.toString()) == null,
            "paid external primary has debit and receipt without due or legacy " + context);
        var world = emptyContainer();
        var offline = queue(world, id -> null);
        offline.enqueue(refund);
        check(world.isEmpty() && paid(7) && count() == 1 && data.isEmpty()
            && Arrays.equals(primary, Files.readAllBytes(file)),
            "offline repeat preserves one payment without recreating rollback " + context);
        offline.close();
    }

    private void interruptConfirmation(Path complete, String marker, PendingBedRefund refund) throws Exception {
        Files.copy(file, complete);
        var original = data;
        try {
            data = emptyContainer();
            load();
            switch (marker) {
                case "debit" -> data.remove(key("debit"));
                case "due" -> data.set(key("due"), PersistentDataType.BYTE_ARRAY, new byte[]{9});
                case "legacy" -> data.set(new NamespacedKey(sc, "bed_refund_" + refund.getId()),
                    PersistentDataType.BYTE_ARRAY, new byte[]{9});
                default -> throw new AssertionError(marker);
            }
            save();
        } finally {
            data = original;
        }
    }

    private void checkWorldConfirmation() throws Exception {
        var world = emptyContainer();
        var rollback = key("rollback");
        var failure = new IllegalStateException("interrupted rollback confirmation");
        var faults = new ArrayDeque<>(List.of(failure, failure));
        var container = (PersistentDataContainer) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                if (method.getName().equals("get") && rollback.equals(args[0]) && !faults.isEmpty()) {
                    check(world.has(rollback, PersistentDataType.BYTE_ARRAY), "rollback bytes present before failed get");
                    throw faults.remove();
                }
                if (method.getName().equals("set") && rollback.equals(args[0]) && world.has(rollback))
                    throw new AssertionError("rewrote existing rollback");
                return method.invoke(world, args);
            });
        var queue = queue(container);
        var refund = debt(7);
        queue.record(player, refund);
        save();
        online = false;
        try {
            try {
                queue.enqueue(refund);
                throw new AssertionError("accepted unverified rollback");
            } catch (SaveBedRefund.PublicationFailure expected) {
                check(expected.getCause() == failure, "new rollback retains confirmation failure");
            }
            var bytes = world.get(rollback, PersistentDataType.BYTE_ARRAY);
            try {
                queue.enqueue(refund);
                throw new AssertionError("accepted unreadable prior rollback");
            } catch (SaveBedRefund.Conflict expected) {
                check(expected.getCause() == failure, "existing rollback retains read conflict");
            }
            queue.enqueue(refund);
            check(count() == 0 && Arrays.equals(bytes, world.get(rollback, PersistentDataType.BYTE_ARRAY)),
                "identical retry preserves rollback bytes before login");
        } finally {
            online = true;
        }
        queue.recover(player);
        queue.retry();
        queue.enqueue(refund);
        queue.retry();
        check(count() == 1 && paid(7) && world.isEmpty() && data.isEmpty(), "one credit after confirmation retry");
        queue.close();
        slots[7] = null;
        save();
    }

    private void checkReplacedRollback() {
        var world = emptyContainer();
        var rollback = key("rollback");
        var refund = debt(7);
        var other = new PendingBedRefund(refund.getId(), new UUID(8, 167), 7, mode, refund.getItem());
        var foreign = BedRefundRecordCodec.INSTANCE.encode(other);
        var container = (PersistentDataContainer) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                var result = method.invoke(world, args);
                if (method.getName().equals("set") && rollback.equals(args[0]))
                    world.set(rollback, PersistentDataType.BYTE_ARRAY, foreign);
                return result;
            });
        var queue = queue(container, id -> null);
        try {
            queue.enqueue(refund);
            throw new AssertionError("accepted another owner's rollback");
        } catch (SaveBedRefund.Conflict expected) {
            check(expected.getCause() == null && Arrays.equals(foreign, world.get(rollback, PersistentDataType.BYTE_ARRAY)),
                "confirmed different owner is a conflict after write");
        }
        queue.close();
    }

    private PendingBedRefund debt(int id) {
        return new PendingBedRefund(new UUID(164,id),owner,id,PlayerMode.SURVIVAL,
            new ItemData(ItemStack.of(Material.WHITE_BED).serializeAsBytes()));
    }

    private void checkRecoveryBoundaries(PersistentDataContainer world) throws Exception {
        slots[7] = null;
        check(Files.notExists(file), "first checkpoint has no primary");
        var first = debt(7);
        refunds.record(player, first);
        refunds.enqueue(first);
        refunds.enqueue(first);
        long readsAfterPayment = dataReads;
        tick();
        check(dataReads == readsAfterPayment && paid(7) && count() == 1 && !world.has(key("rollback")), "one first-save credit despite repeated publication");
        slots[7] = null;
        save();
        for (String part : List.of("BukkitValues", "debit_", "due_", "receipt_", "")) checkMalformed(part);
        for (boolean conflict : List.of(false, true)) checkWorldProgress(conflict);
        for (String marker : List.of("debit", "due", "receipt")) checkCleanup(marker);
        for (Fault fault : Fault.values()) checkCompensation(fault);
        checkNestedCredit();
        checkRecipientIsolation();
        checkEligibilityAfterSave(true);
        checkEligibilityAfterSave(false);
        checkSessionAfterCheckpoint();
        checkFinalPublication(false);
        checkFinalPublication(true);
    }

    private PersistentDataContainer emptyContainer() {
        return ItemStack.of(Material.DIAMOND).getItemMeta().getPersistentDataContainer();
    }

    private BedRefundQueue queue(PersistentDataContainer world) {
        return queue(world, id -> online && id.equals(owner) ? player : null);
    }

    private BedRefundQueue queue(PersistentDataContainer world, Function1<UUID, Player> find) {
        ProfileAccess access = id -> blocked ? new ProfileState.Unavailable(mode) : ProfileState.admitted(mode);
        var guard = new ProfileActionGuard(access, () -> ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot.Companion.recovery());
        var recipients = new BedRefundRecipients(access, guard, find);
        return BedRefundQueue.Companion.load(sc, recipients, files, world);
    }

    private NamespacedKey key(String part) {
        return new NamespacedKey(sc, "bed_refund_" + part + "_" + debt(7).getId());
    }

    private void checkMalformed(String part) throws Exception {
        var world = emptyContainer();
        var queue = queue(world);
        var tag = CompoundBinaryTag.builder();
        if (part.equals("BukkitValues")) tag.putString(part, "wrong type");
        else tag.put("BukkitValues", CompoundBinaryTag.builder()
            .putString("sharecontrol:bed_refund_" + part + debt(7).getId(), "wrong type").build());
        BinaryTagIO.writer().write(tag.build(), file, BinaryTagIO.Compression.GZIP);
        var before = Files.readAllBytes(file);
        queue.record(player, debt(7));
        queue.enqueue(debt(7));
        queue.retry();
        check(Arrays.equals(before, Files.readAllBytes(file)) && count() == 0 && world.has(key("rollback")),
            "preserve malformed primary " + part);
        queue.close();
        data = emptyContainer();
        save();
    }

    private void checkWorldProgress(boolean conflict) throws Exception {
        var world = emptyContainer();
        var queue = queue(interruptMarker(world, key("rollback"), Fault.AFTER));
        queue.record(player, debt(7));
        failedSave = true;
        try {
            queue.enqueue(debt(7));
            throw new AssertionError("world interruption escaped publication");
        } catch (SaveBedRefund.PublicationFailure failure) {
            check(failure.getCause() != null && world.has(key("rollback")), "world write took effect before throw");
        } finally {
            failedSave = false;
        }
        save();
        var bytes = world.get(key("rollback"), PersistentDataType.BYTE_ARRAY);
        if (conflict) world.set(key("rollback"), PersistentDataType.BYTE_ARRAY, new byte[]{9, 8, 7});
        blocked = true;
        queue.recover(player);
        blocked = false;
        if (conflict) {
            try {
                queue.enqueue(debt(7));
                throw new AssertionError("accepted different world evidence");
            } catch (SaveBedRefund.Conflict expected) {
                queue.retry();
                check(count() == 0 && Arrays.equals(world.get(key("rollback"), PersistentDataType.BYTE_ARRAY),
                    new byte[]{9, 8, 7}), "preserve world conflict after recovery");
            }
            world.set(key("rollback"), PersistentDataType.BYTE_ARRAY, bytes);
            queue.recover(player);
        }
        queue.enqueue(debt(7));
        queue.retry();
        check(paid(7) && count() == 1 && world.isEmpty() && data.isEmpty(), "recover both publication records " + conflict);
        queue.close();
        slots[7] = null;
        save();
    }

    private void checkCleanup(String marker) throws Exception {
        var original = data;
        var world = emptyContainer();
        var queue = queue(world);
        data = interruptRemoval(original, key(marker), marker.equals("receipt") ? Fault.SILENT : Fault.AFTER);
        queue.record(player, debt(7));
        queue.enqueue(debt(7));
        data = original;
        check(count() == 1 && data.has(key("receipt")), "confirmed before cleanup failure " + marker);
        if (marker.equals("receipt")) {
            var other = new byte[]{1, 1, 6};
            data.set(key(marker), PersistentDataType.BYTE_ARRAY, other);
            queue.retry();
            check(Arrays.equals(other, data.get(key(marker), PersistentDataType.BYTE_ARRAY)), "preserve changed receipt");
            data.set(key(marker), PersistentDataType.BYTE_ARRAY, new byte[]{1, 1, 7});
        }
        queue.recover(player);
        queue.enqueue(debt(7));
        queue.retry();
        check(count() == 1 && paid(7) && data.isEmpty() && world.isEmpty(), "cleanup only after login " + marker);
        queue.close();
        slots[7] = null;
        save();
    }

    private void checkCompensation(Fault fault) throws Exception {
        var world = emptyContainer();
        var queue = queue(world);
        var original = data;
        var receipt = key("receipt");
        var once = new java.util.concurrent.atomic.AtomicBoolean();
        data = (PersistentDataContainer) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                if (method.getName().equals("remove") && receipt.equals(args[0]) && once.compareAndSet(false, true)) {
                    if (fault == Fault.SILENT) return null;
                    if (fault == Fault.AFTER) method.invoke(original, args);
                    throw new IllegalStateException("rollback removal " + fault);
                }
                return method.invoke(original, args);
            });
        queue.record(player, debt(7));
        duringCredit = true;
        saveFault = fault == Fault.SILENT ? Fault.SILENT : Fault.BEFORE;
        var id = debt(7).getId().toString();
        var warnings = new ArrayList<java.util.logging.LogRecord>();
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord record) {
                if (record.getMessage().contains(id)) warnings.add(record);
            }
            public void close() {}
            public void flush() {}
        };
        sc.getLogger().addHandler(handler);
        try {
            queue.enqueue(debt(7));
        } finally {
            sc.getLogger().removeHandler(handler);
        }
        check(warnings.stream().noneMatch(w -> w.getMessage().contains("also failed")) &&
            warnings.stream().anyMatch(w -> w.getMessage().contains("retry succeeded") && w.getThrown() != null),
            "recovered rollback warning retains technical cause " + fault);
        check(once.get() && !data.has(receipt) && count() == 0, "verified compensation " + fault);
        data = original;
        save();
        queue.close();
        data = emptyContainer();
        load();
        var reopened = queue(world);
        reopened.recover(player);
        reopened.retry();
        check(count() == 1 && paid(7) && data.isEmpty(), "one payment after saved compensation " + fault);
        reopened.close();
        slots[7] = null;
        save();
    }

    private void checkNestedCredit() throws Exception {
        var queue = queue(emptyContainer());
        var other = new PendingBedRefund(new UUID(164, 170), owner, 7, PlayerMode.SURVIVAL,
            new ItemData(ItemStack.of(Material.DIAMOND).serializeAsBytes()));
        slots[6] = slots[8] = null;
        blocked = true;
        for (var value : List.of(debt(7), other)) {
            queue.record(player, value);
            queue.enqueue(value);
        }
        blocked = false;
        duringCredit = true;
        saveFault = Fault.AFTER;
        beforeSave = () -> blocked = true;
        queue.retry();
        check(count() == 0 && slots[7] == null, "rollback after first disk credit");
        blocked = false;
        beforeSave = () -> {
            queue.retry();
            check(slots[7] == null, "same recipient excluded during compensation save");
            slots[7] = ItemStack.of(Material.GOLD_INGOT);
        };
        queue.retry();
        check(paid(6) && ItemStack.of(Material.GOLD_INGOT).equals(slots[7]) &&
            ItemStack.of(Material.DIAMOND).equals(slots[8]) && data.isEmpty(), "fresh slot and independent second credit");
        queue.close();
        slots[6] = slots[8] = ItemStack.of(Material.STONE, 64);
        slots[7] = null;
        save();
    }

    private void checkRecipientIsolation() throws Exception {
        var peer = new ProfileActor(new UUID(8, 167), mode, log) {};
        peer.prepare(file.getParent());
        var world = emptyContainer();
        var players = Map.of(owner, player, peer.owner, peer.player);
        var queue = queue(world, players::get);
        var first = debt(7);
        var second = debt(8);
        var independent = new PendingBedRefund(new UUID(164, 171), peer.owner, 2, mode, first.getItem());
        slots[8] = null;
        blocked = true;
        for (var refund : List.of(first, second, independent)) {
            queue.record(players.get(refund.getPlayerId()), refund);
            queue.enqueue(refund);
        }
        blocked = false;
        beforeSave = () -> {
            long reads = dataReads;
            queue.recover(player);
            queue.retry();
            check(dataReads == reads && paid(7) && slots[8] == null,
                "nested login and retry leave both debts of the active recipient untouched");
            check(ItemStack.of(Material.WHITE_BED).equals(peer.slots[2]) && peer.data.isEmpty(),
                "another recipient completes during the first credit");
            throw new IllegalStateException("interrupt first recipient before save");
        };
        queue.retry();
        check(slots[7] == null && paid(8) && count() == 1, "second debt proceeds after interrupted credit");
        queue.retry();
        queue.retry();
        check(paid(7) && paid(8) && count() == 2 && data.isEmpty() && world.isEmpty(),
            "retry completes the interrupted debt once");
        var saved = BinaryTagIO.reader().read(peer.file, BinaryTagIO.Compression.GZIP);
        var receipt = new NamespacedKey(sc, "bed_refund_receipt_" + independent.getId());
        check(ItemStack.deserializeBytes(saved.getByteArray("slot2")).equals(peer.slots[2]) &&
            Arrays.equals(saved.getCompound("BukkitValues").getByteArray(receipt.toString()), new byte[]{1, 1, 2}),
            "independent credit saved with its own receipt");
        queue.close();
        slots[7] = null;
        slots[8] = ItemStack.of(Material.STONE, 64);
        save();
    }

    private void checkEligibilityAfterSave(boolean checkpoint) throws Exception {
        var world = emptyContainer();
        var queue = queue(world);
        queue.record(player, debt(7));
        duringCredit = !checkpoint;
        saveFault = checkpoint ? Fault.SILENT : Fault.AFTER;
        queue.enqueue(debt(7));
        check(count() == 0, "credit not confirmed before eligibility change");
        beforeSave = () -> mode = PlayerMode.ADVENTURE;
        queue.retry();
        queue.retry();
        check(count() == 0 && data.has(key("debit")) && !data.has(key("receipt")),
            "new profile receives nothing after " + (checkpoint ? "checkpoint" : "rollback save"));
        mode = PlayerMode.SURVIVAL;
        queue.retry();
        queue.retry();
        check(paid(7) && count() == 1 && data.isEmpty() && world.isEmpty(), "original profile remains eligible");
        queue.close();
        slots[7] = null;
        save();
    }

    private void checkSessionAfterCheckpoint() throws Exception {
        var world = emptyContainer();
        var current = new HashMap<UUID, Player>();
        current.put(owner, player);
        var queue = queue(world, current::get);
        var replacement = new ProfileActor(owner, mode, log) {};
        var refund = debt(7);
        queue.record(player, refund);
        duringCredit = false;
        saveFault = Fault.SILENT;
        queue.enqueue(refund);
        afterSave = () -> {
            replacement.prepare(file.getParent());
            current.put(owner, replacement.player);
        };
        queue.retry();
        check(replacement.player != null && count() == 0 && replacement.slots[7] == null &&
            replacement.data.has(key("due")) && !replacement.data.has(key("receipt")),
            "checkpoint session change stops the active credit");
        queue.retry();
        queue.retry();
        check(count() == 0 && ItemStack.of(Material.WHITE_BED).equals(replacement.slots[7]) &&
            replacement.data.isEmpty() && world.isEmpty(), "only the replacement session receives one bed");
        verifySavedCredit(refund, "replacement session saves the matching bed and receipt");
        queue.close();
        data = emptyContainer();
        save();
    }

    private void checkFinalPublication(boolean bothFail) throws Exception {
        var world = emptyContainer();
        var queue = queue(bothFail ? interruptMarker(world, key("rollback"), Fault.BEFORE) : world);
        queue.record(player, debt(7));
        save();
        var original = data;
        data = interruptMarker(original, key("due"), Fault.BEFORE);
        queue.close();
        try {
            queue.enqueue(debt(7));
            if (bothFail) throw new AssertionError("missing final publication failure");
        } catch (SaveBedRefund.PublicationFailure failure) {
            check(bothFail && failure.getCause() != null, "double failure reported at stop");
        } finally {
            data = original;
        }
        queue.retry();
        check(world.has(key("rollback")) != bothFail && count() == 0 && data.has(key("debit")),
            "closed queue retains evidence without delivery " + bothFail);
        if (!bothFail) {
            var recovered = queue(interruptRemoval(world, key("rollback"), Fault.AFTER));
            recovered.recover(player);
            check(paid(7) && world.isEmpty() && data.has(key("receipt")), "world removal before exception");
            recovered.retry();
            check(count() == 1 && data.isEmpty(), "finish world retirement without another credit");
            recovered.close();
        }
        slots[7] = null;
        data = emptyContainer();
        save();
    }

    private void checkPublicationFaults() throws Exception {
        int sequence = 100;
        for (String step : List.of("debit", "due", "checkpoint", "receipt", "credit")) {
            for (Fault fault : Fault.values()) {
                var debt = new PendingBedRefund(new UUID(164, sequence++), owner, 7, PlayerMode.SURVIVAL, debt(7).getItem());
                slots[7] = null;
                save();
                var original = data;
                try {
                    exerciseFault(debt, step, fault);
                } finally {
                    data = original;
                    saveFault = null;
                }
                check(count() == 0, "no provisional credit " + step + " " + fault);
                if (step.equals("credit")) verifyCreditCheckpoint(debt, fault);
                if (step.equals("debit")) refunds.record(player, debt);
                if (step.equals("debit") || step.equals("due") || step.equals("checkpoint")) refunds.enqueue(debt);
                tick();
                tick();
                check(count() == 1 && paid(7) && data.getKeys().isEmpty(),
                    "one matching credit after " + step + " " + fault);
                slots[7] = ItemStack.of(Material.STONE, 64);
                save();
            }
        }
    }

    private void verifyCreditCheckpoint(PendingBedRefund debt, Fault fault) throws Exception {
        if (fault == Fault.AFTER) {
            verifySavedCredit(debt, "saved credit and receipt before exception");
            return;
        }
        var tag = BinaryTagIO.reader().read(file, BinaryTagIO.Compression.GZIP);
        var key = new NamespacedKey(sc, "bed_refund_receipt_" + debt.getId());
        var values = tag.getCompound("BukkitValues");
        check(tag.get("slot7") == null && values.get(key.toString()) == null, "missing credit and receipt " + fault);
    }

    private void verifySavedCredit(PendingBedRefund debt, String label) throws Exception {
        var tag = BinaryTagIO.reader().read(file, BinaryTagIO.Compression.GZIP);
        var key = new NamespacedKey(sc, "bed_refund_receipt_" + debt.getId());
        var values = tag.getCompound("BukkitValues");
        check(ItemStack.deserializeBytes(tag.getByteArray("slot7")).equals(ItemStack.of(Material.WHITE_BED)) &&
            Arrays.equals(values.getByteArray(key.toString()), new byte[]{1, 1, 7}), label);
    }

    private void exerciseFault(PendingBedRefund debt, String step, Fault fault) {
        boolean checkpoint = step.equals("checkpoint");
        if (checkpoint || step.equals("credit")) {
            duringCredit = !checkpoint;
            saveFault = fault;
        } else {
            data = interruptMarker(data, new NamespacedKey(sc, "bed_refund_" + step + "_" + debt.getId()), fault);
        }
        try {
            refunds.record(player, debt);
            if (step.equals("debit")) throw new AssertionError("unconfirmed debit accepted");
            refunds.enqueue(debt);
            if (step.equals("due") || (checkpoint && fault != Fault.SILENT))
                throw new AssertionError("unconfirmed publication accepted");
        } catch (SaveBedRefund.DebitFailure failure) {
            check(step.equals("debit") && failure.getCause() != null, "typed debit failure " + fault);
        } catch (SaveBedRefund.PublicationFailure failure) {
            check((step.equals("due") || checkpoint) && failure.getCause() != null, "typed publication failure " + fault);
        }
    }

    private PersistentDataContainer interruptMarker(PersistentDataContainer target, NamespacedKey key, Fault fault) {
        return interrupt(target, key, fault, "set");
    }

    private PersistentDataContainer interruptRemoval(PersistentDataContainer target, NamespacedKey key, Fault fault) {
        return interrupt(target, key, fault, "remove");
    }

    private PersistentDataContainer interrupt(PersistentDataContainer target, NamespacedKey key, Fault fault, String op) {
        return (PersistentDataContainer) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                if (method.getName().equals(op) && key.equals(args[0])) {
                    if (fault == Fault.SILENT) return null;
                    if (fault == Fault.AFTER) method.invoke(target, args);
                    throw new IllegalStateException("interrupted marker " + fault);
                }
                return method.invoke(target, args);
            });
    }

    private boolean paid(int slot) {
        return ItemStack.of(Material.WHITE_BED).equals(slots[slot]);
    }

    private void tick() { refunds.retry(); }
    private long count() { return Arrays.stream(slots).filter(i -> i!=null && i.getType()==Material.WHITE_BED).mapToInt(ItemStack::getAmount).sum(); }
}
