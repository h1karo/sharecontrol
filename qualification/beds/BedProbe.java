// SPDX-FileCopyrightText: 2026 ShareControl
 // SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.nio.ByteBuffer;
import java.util.*;

public final class BedProbe extends JavaPlugin implements Listener {
    private Player player;
    private World world;
    private Block foot, head, support;
    private byte[][] originalMarks;

    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        later(800, () -> { throw new AssertionError("bed scenario timeout"); });
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void join(PlayerJoinEvent event) {
        check(event.getPlayer().getName().equals("PlanEight"), "expected player");
        player = event.getPlayer();
        switch (System.getProperty("bed.phase", "server")) {
            case "server" -> later(5, this::start);
            case "credit" -> resume(true);
            case "placed" -> resume(false);
            default -> throw new AssertionError("unknown bed phase");
        }
    }

    private void start() {
        check(player.getGameMode() == GameMode.SURVIVAL, "Survival player");
        world = player.getWorld();
        // Adjacent halves straddle the x=15/16 chunk boundary.
        foot = world.getBlockAt(15, 91, 4);
        head = world.getBlockAt(16, 91, 4);
        support = foot.getRelative(BlockFace.DOWN);
        for (var b : List.of(foot, head)) {
            b.getChunk().addPluginChunkTicket(this);
            b.setType(Material.AIR, false);
            var base = b.getRelative(BlockFace.DOWN);
            base.setType(Material.STONE, false);
            markSupport(base);
        }
        world.getBlockAt(14, 90, 3).setType(Material.STONE, false);
        check(player.teleport(new Location(world, 14.5, 91, 3.5)), "nearby player");
        originalMarks = marks();
        check(originalMarks[0] != null && originalMarks[1] != null &&
            originalMarks[2] == null && originalMarks[3] == null, "original support and target marks");
        getLogger().info("BED MARKS before=" + Arrays.deepToString(originalMarks));
        attempt(true);
    }

    private void attempt(boolean remainder) {
        var inv = player.getInventory();
        inv.clear();
        var bed = ItemStack.of(Material.WHITE_BED);
        if (remainder) bed.editMeta(meta -> meta.setUseRemainder(ItemStack.of(Material.DIAMOND)));
        inv.setItemInMainHand(bed);
        var held = inv.getItemInMainHand();
        var expected = held.clone();
        check(held.getItemMeta().hasUseRemainder() == remainder, "use remainder setup");
        var interaction = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, held, support,
            BlockFace.UP, EquipmentSlot.HAND);
        interaction.callEvent();
        check(interaction.useItemInHand() != Event.Result.DENY, "interaction allowed");
        var previous = List.of(foot.getState(), head.getState());
        for (var block : List.of(foot, head)) {
            var data = (Bed) Material.WHITE_BED.createBlockData();
            data.setFacing(BlockFace.EAST);
            data.setPart(block == foot ? Bed.Part.FOOT : Bed.Part.HEAD);
            block.setBlockData(data, false);
        }
        var placement = new BlockMultiPlaceEvent(previous, support, held, player, true, EquipmentSlot.HAND);
        boolean accepted = placement.callEvent();
        getLogger().info("BED EVENT remainder=" + remainder + " accepted=" + accepted +
            " cancelled=" + placement.isCancelled() + " hand=" + inv.getItemInMainHand() +
            " targets=" + foot.getType() + "/" + head.getType());
        check(accepted != remainder && placement.isCancelled() == remainder, "placement verdict");
        check(expected.equals(inv.getItemInMainHand()) && !inv.contains(Material.DIAMOND), "event left inventory unchanged");
        // Apply the fixture's simulated consequences only after the event verdict.
        if (!accepted) {
            simulateRollback(previous, inv, expected);
        } else {
            simulateDebit(inv);
        }
    }

    private void simulateRollback(List<org.bukkit.block.BlockState> previous, PlayerInventory inv, ItemStack expected) {
        previous.forEach(state -> state.update(true, false));
        getLogger().info("BED FIXTURE restored both blocks after veto");
        later(5, () -> {
            check(foot.getType().isAir() && head.getType().isAir(), "veto restored both blocks");
            check(expected.equals(inv.getItemInMainHand()) && !inv.contains(Material.DIAMOND), "modified bed retained, no diamond");
            getLogger().info("BED MARKS veto=" + Arrays.deepToString(marks()) + " hand=" + inv.getItemInMainHand());
            check(Arrays.deepEquals(originalMarks, marks()), "veto preserved both target and support marks");
            check(world.getEntitiesByClass(Item.class).isEmpty(), "no dropped items");
            attempt(false);
        });
    }

    private void simulateDebit(PlayerInventory inv) {
        inv.setItemInMainHand(null);
        getLogger().info("BED FIXTURE consumed one ordinary bed after acceptance");
        later(5, () -> {
            check(foot.getType() == Material.WHITE_BED && head.getType() == Material.WHITE_BED, "complete cross-chunk bed");
            check(inv.getItemInMainHand().isEmpty() && !inv.contains(Material.DIAMOND), "one bed consumed");
            getLogger().info("BED MARKS accepted=" + Arrays.deepToString(marks()) + " hand=" + inv.getItemInMainHand());
            check(Arrays.deepEquals(originalMarks, marks()), "ordinary placement leaves target unmarked and supports intact");
            check(world.getEntitiesByClass(Item.class).isEmpty(), "no dropped items");
            getLogger().info("BED PASS veto and ordinary cross-chunk placement");
            nativeSurvival(true);
        });
    }

    private Block nativeFoot;
    private Block nativeHead;
    private int nativeEvents;

    @EventHandler(priority = EventPriority.MONITOR)
    public void observePlacement(BlockMultiPlaceEvent event) {
        if (nativeFoot != null && event.getBlock().equals(nativeFoot)) {
            nativeEvents++;
            getLogger().info("BED NATIVE event=" + nativeEvents + " cancelled=" + event.isCancelled());
        }
    }

    private void useBed(ItemStack stack) {
        player.getInventory().setItemInMainHand(stack);
        var handle = ((CraftPlayer) player).getHandle();
        handle.setYRot(-90f);
        var base = new BlockPos(nativeFoot.getX(), nativeFoot.getY() - 1, nativeFoot.getZ());
        int before = nativeEvents;
        handle.gameMode.useItemOn(handle, handle.level(), handle.getMainHandItem(), InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(base), Direction.UP, base, false));
        check(nativeEvents == before + 1, "server dispatched a bed placement");
    }

    private void nativeSurvival(boolean remainder) {
        nativeFoot = world.getBlockAt(15, 91, 2);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) {
            var base = block.getRelative(BlockFace.DOWN);
            base.setType(Material.STONE, false);
            markSupport(base);
        }
        var left = mark(nativeFoot.getRelative(BlockFace.DOWN));
        var right = mark(nativeHead.getRelative(BlockFace.DOWN));
        var bed = ItemStack.of(Material.WHITE_BED);
        if (remainder) bed.editMeta(meta -> meta.setUseRemainder(ItemStack.of(Material.DIAMOND)));
        var expected = bed.clone();
        useBed(bed);
        if (!remainder) checkBedUse(Event.Result.DENY);
        later(20, () -> {
            var inv = player.getInventory();
            check(!inv.contains(Material.DIAMOND) && world.getEntitiesByClass(Item.class).isEmpty(), "no remainder reward");
            check(mark(nativeFoot) == null && mark(nativeHead) == null, "native targets unmarked");
            check(Arrays.equals(left, mark(nativeFoot.getRelative(BlockFace.DOWN))) &&
                Arrays.equals(right, mark(nativeHead.getRelative(BlockFace.DOWN))), "support records preserved");
            if (remainder) {
                check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "native veto leaves air");
                check(expected.equals(inv.getItemInMainHand()), "native veto retains exact item");
                nativeSurvival(false);
            } else {
                check(inv.getItemInMainHand().isEmpty(), "native debit consumes one bed");
                checkPair();
                checkBedUse(Event.Result.DEFAULT);
                conflictingSwitch();
            }
        });
    }

    private void checkBedUse(Event.Result expected) {
        var use = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, nativeHead,
            BlockFace.UP, EquipmentSlot.HAND);
        use.setUseInteractedBlock(Event.Result.DEFAULT);
        use.callEvent();
        check(use.useInteractedBlock() == expected, "unmarked bed interaction " + expected);
    }

    private boolean switching;
    private boolean substitute;
    private boolean cancelBreak;
    private boolean refill;
    private byte[] refillMark;

    @EventHandler(priority = EventPriority.NORMAL)
    public void requestSwitch(BlockMultiPlaceEvent event) {
        if (switching && event.getBlock().equals(nativeFoot)) {
            switching = false;
            player.setGameMode(GameMode.CREATIVE);
        }
    }

    private void conflictingSwitch() {
        nativeFoot = world.getBlockAt(15, 91, 6);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        switching = true;
        useBed(ItemStack.of(Material.WHITE_BED));
        check(!switching && player.getGameMode() == GameMode.SURVIVAL, "reserved profile blocks switch");
        later(5, () -> {
            check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "conflicting placement veto");
            check(mark(nativeFoot) == null && mark(nativeHead) == null, "veto leaves no marks");
            check(player.getInventory().getItemInMainHand().equals(ItemStack.of(Material.WHITE_BED)), "no debit on veto");
            getLogger().info("BED PASS pending use and conflicting mode switch");
            detachedRollback();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void replaceHand(PlayerInteractEvent event) {
        if (substitute && nativeFoot.getRelative(BlockFace.DOWN).equals(event.getClickedBlock())) {
            substitute = false;
            player.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND, 2));
        }
    }

    private void detachedRollback() {
        substitute = true;
        useBed(ItemStack.of(Material.WHITE_BED));
        checkPair();
        var inv = player.getInventory();
        check(!substitute && inv.getItemInMainHand().equals(ItemStack.of(Material.DIAMOND)), "native debit on replacement");
        nativeHead.setType(Material.STONE, false);
        markSupport(nativeHead);
        var replacement = mark(nativeHead);
        later(45, () -> {
            check(nativeFoot.getType().isAir() && mark(nativeFoot) == null, "rollback restored original foot");
            check(nativeHead.getType() == Material.STONE && Arrays.equals(replacement, mark(nativeHead)), "new head retained");
            var items = Arrays.stream(inv.getContents()).filter(item -> item != null && !item.isEmpty()).toList();
            check(items.equals(List.of(ItemStack.of(Material.DIAMOND, 2))), "exactly one matching refund after retries");
            check(world.getEntitiesByClass(Item.class).isEmpty(), "refund never dropped");
            check(player.getPersistentDataContainer().getKeys().stream().noneMatch(key -> key.getKey().startsWith("bed_refund_")),
                "no outstanding player debit, due or receipt");
            check(getServer().getWorlds().getFirst().getPersistentDataContainer().getKeys().stream()
                .noneMatch(key -> key.toString().startsWith("sharecontrol:bed_refund_rollback_")),
                "no outstanding primary world rollback");
            getLogger().info("BED PASS detached debit and one refund with replacement head");
            inv.clear();
            creativeBed(false);
        });
    }

    private void checkPair() {
        check(nativeFoot.getBlockData() instanceof Bed a && nativeHead.getBlockData() instanceof Bed b &&
            a.getPart() == Bed.Part.FOOT && b.getPart() == Bed.Part.HEAD &&
            a.getFacing() == BlockFace.EAST && b.getFacing() == BlockFace.EAST, "complete east-facing bed");
    }

    private void creativeBed(boolean breakHead) {
        nativeFoot = world.getBlockAt(12, 91, 4);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        player.setGameMode(GameMode.CREATIVE);
        later(5, () -> {
            check(player.getGameMode() == GameMode.CREATIVE, "Creative builder ready");
            useBed(ItemStack.of(Material.WHITE_BED));
            later(5, () -> {
                checkPair();
                var record = mark(nativeFoot);
                check(record != null && ByteBuffer.wrap(record).getInt(4) == 2 &&
                    Arrays.equals(record, mark(nativeHead)), "shared revision on both halves");
                player.setGameMode(GameMode.SURVIVAL);
                later(5, () -> {
                    if (breakHead || refill) {
                        mineBed(breakHead, record);
                    } else {
                        checkPermissionRollback(record);
                    }
                });
            });
        });
    }

    // Dispatch a break without Paper's removal callback. Permission resolution can change the world.
    private void checkPermissionRollback(byte[] record) {
        Player actor = (Player) java.lang.reflect.Proxy.newProxyInstance(getClassLoader(),
            new Class<?>[]{Player.class}, (proxy, method, args) -> {
                if (method.getName().equals("hasPermission") && "sharecontrol.bypass.protected-break".equals(args[0])) {
                    nativeHead.setType(Material.AIR, false);
                    return true;
                }
                return method.invoke(player, args);
            });
        var event = new BlockBreakEvent(nativeFoot, actor);
        check(event.callEvent() && nativeHead.getType().isAir(), "permission callback removed head");
        later(5, () -> {
            checkPair();
            check(Arrays.equals(record, mark(nativeFoot)) && Arrays.equals(record, mark(nativeHead)), "rollback marks");
            check(world.getEntitiesByClass(Item.class).isEmpty(), "unconfirmed break drops nothing");
            getLogger().info("BED PASS unconfirmed removal restores pre-permission pair");
            mineBed(false, record);
        });
    }

    private void mineBed(boolean breakHead, byte[] record) {
        var target = breakHead ? nativeHead : nativeFoot;
        check(player.getGameMode() == GameMode.SURVIVAL && player.getInventory().isEmpty(), "empty Survival profile");
        int xp = player.calculateTotalExperiencePoints();
        check(!player.breakBlock(target), "protected half denied");
        later(5, () -> {
            checkPair();
            check(Arrays.equals(record, mark(nativeFoot)) && Arrays.equals(record, mark(nativeHead)), "denial preserves pair");
            var grant = player.addAttachment(this, "sharecontrol.bypass.protected-break", true);
            cancelBreak = true;
            check(!player.breakBlock(target) && !cancelBreak, "later plugin cancels permitted break");
            later(5, () -> {
                checkPair();
                check(Arrays.equals(record, mark(nativeFoot)) && Arrays.equals(record, mark(nativeHead)), "cancelled marks");
                check(player.getInventory().isEmpty() && player.calculateTotalExperiencePoints() == xp, "cancelled rewards");
                finishBreak(target, grant, xp, record, breakHead);
            });
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cancelBreak(BlockBreakEvent event) {
        if (cancelBreak && (event.getBlock().equals(nativeFoot) || event.getBlock().equals(nativeHead))) {
            cancelBreak = false;
            event.setCancelled(true);
        }
    }

    private void finishBreak(Block target, org.bukkit.permissions.PermissionAttachment grant, int xp,
                             byte[] record, boolean breakHead) {
        check(player.breakBlock(target), "bypass permits removal");
        player.removeAttachment(grant);
        later(20, () -> {
            if (refill) {
                check(nativeFoot.getType().isAir() && mark(nativeFoot) == null, "dismantled foot cleared");
                check(nativeHead.getType() == Material.STONE && refillMark != null &&
                    Arrays.equals(refillMark, mark(nativeHead)), "refill and new mark preserved");
            } else {
                check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "both halves removed");
                check(mark(nativeFoot) == null && mark(nativeHead) == null, "both records cleared");
            }
            check(player.getInventory().isEmpty() && player.calculateTotalExperiencePoints() == xp &&
                world.getEntitiesByClass(Item.class).isEmpty() &&
                world.getEntitiesByClass(ExperienceOrb.class).isEmpty(), "no rewards after dismantle");
            getLogger().info("BED NATIVE dismantled head=" + breakHead + " record=" + HexFormat.of().formatHex(record));
            if (refill) {
                getLogger().info("BED PASS late cancellation and marked refill after dismantle");
                getLogger().info("BED PASS native placement and bypass on both halves");
                afterSettlement = () -> offlinePlacement(true);
            } else if (!breakHead) {
                creativeBed(true);
            } else {
                refill = true;
                creativeBed(false);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void refill(BlockDropItemEvent event) {
        if (refill && event.getBlock().equals(nativeFoot)) {
            check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "removed pair before refill");
            nativeHead.setType(Material.STONE, false);
            markSupport(nativeHead);
            refillMark = mark(nativeHead);
        }
    }

    // Place after ShareControl's NORMAL settlement so Paper can finish the kick before the next one.
    private Runnable afterSettlement;
    private UUID disconnecting;

    @EventHandler(priority = EventPriority.MONITOR)
    public void placeAfterSettlement(ServerTickEndEvent event) {
        if (afterSettlement == null) return;
        var action = afterSettlement;
        afterSettlement = null;
        action.run();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void beforeSettlement(ServerTickEndEvent event) {
        if (disconnecting == null) return;
        check(Bukkit.getPlayer(disconnecting) == null && !player.isConnected(), "quit before tick settlement");
        check(proofs().isEmpty(), "no proof until settlement");
        getLogger().info("BED OFFLINE owner=" + disconnecting + " disconnected before settlement");
        disconnecting = null;
    }

    private void offlinePlacement(boolean rollback) {
        nativeFoot = world.getBlockAt(15, 91, rollback ? 5 : 3);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) {
            check(block.getType().isAir() && mark(block) == null, "fresh offline target");
            block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        }
        check(player.getGameMode() == GameMode.SURVIVAL, "eligible Survival owner");
        check(proofs().isEmpty(), "no earlier world proof");
        useBed(ItemStack.of(Material.WHITE_BED));
        checkPair();
        check(player.getInventory().isEmpty(), "server consumed the bed");
        var debit = debitKey();
        var bytes = player.getPersistentDataContainer().get(debit, PersistentDataType.BYTE_ARRAY);
        check(bytes != null && bytes.length > 0, "debit before disconnect");
        if (rollback) {
            // A newer head prevents commit. Only the original foot belongs to this rollback.
            nativeHead.setType(Material.STONE, false);
            markSupport(nativeHead);
        }
        var replacement = mark(nativeHead);
        var owner = player.getUniqueId();
        player.kick(net.kyori.adventure.text.Component.text("Offline settlement"));
        disconnecting = owner;
        getLogger().info("BED OFFLINE kick after debit=" + debit);
        later(25, () -> {
            check(disconnecting == null && Bukkit.getPlayer(owner) == null, "owner remains offline");
            checkProof(debit, bytes, rollback);
            if (rollback) {
                check(nativeFoot.getType().isAir() && nativeHead.getType() == Material.STONE &&
                    replacement != null && Arrays.equals(replacement, mark(nativeHead)),
                    "restored foot and preserved replacement");
            } else {
                checkPair();
            }
            check(world.getEntitiesByClass(Item.class).isEmpty(), "no offline drops");
            getLogger().info("BED PASS offline " + (rollback ? "rollback" : "commit") + " " + debit);
            Bukkit.shutdown();
        });
    }

    private Set<NamespacedKey> proofs() {
        var keys = new HashSet<NamespacedKey>();
        for (var key : world.getPersistentDataContainer().getKeys()) {
            if (key.toString().startsWith("sharecontrol:bed_refund_")) keys.add(key);
        }
        return keys;
    }

    private NamespacedKey debitKey() {
        var keys = player.getPersistentDataContainer().getKeys().stream()
            .filter(key -> key.toString().startsWith("sharecontrol:bed_refund_debit_")).toList();
        check(keys.size() == 1, "one debit");
        return keys.getFirst();
    }

    private void checkProof(NamespacedKey debit, byte[] bytes, boolean rollback) {
        var proof = NamespacedKey.fromString(debit.toString().replace("_debit_", rollback ? "_rollback_" : "_placed_"));
        check(proofs().equals(Set.of(proof)) && bytes != null &&
            Arrays.equals(bytes, world.getPersistentDataContainer().get(proof, PersistentDataType.BYTE_ARRAY)),
            "one matching world proof");
    }

    private void resume(boolean rollback) {
        world = player.getWorld();
        var debit = debitKey();
        checkProof(debit, player.getPersistentDataContainer().get(debit, PersistentDataType.BYTE_ARRAY), rollback);
        check(player.getInventory().isEmpty(), "saved debit precedes recovery");
        later(45, () -> {
            var items = Arrays.stream(player.getInventory().getContents()).filter(i -> i != null && !i.isEmpty()).toList();
            check(items.equals(rollback ? List.of(ItemStack.of(Material.WHITE_BED)) : List.of()), "exact credit after retries");
            check(player.getGameMode() == GameMode.SURVIVAL && world.getEntitiesByClass(Item.class).isEmpty(), "no other reward");
            check(proofs().isEmpty() && !player.getPersistentDataContainer().has(debit), "proof retired after restart");
            getLogger().info("BED PASS restart " + (rollback ? "one credit" : "no credit") + " " + debit);
            if (rollback) {
                afterSettlement = () -> offlinePlacement(false);
            } else {
                Bukkit.shutdown();
            }
        });
    }

    private byte[][] marks() {
        return new byte[][] {mark(foot.getRelative(BlockFace.DOWN)), mark(head.getRelative(BlockFace.DOWN)),
            mark(foot), mark(head)};
    }

    private byte[] mark(Block block) {
        var key = BlockMarkFixture.key(block);
        return block.getChunk().getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
    }

    private void markSupport(Block block) {
        var key = BlockMarkFixture.key(block);
        block.getChunk().getPersistentDataContainer().set(key, PersistentDataType.BYTE_ARRAY,
            BlockMarkFixture.v1("stone", new UUID(15, 10)));
    }

    private void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private void later(int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try { action.run(); } catch (Throwable problem) {
                problem.printStackTrace();
                Bukkit.shutdown();
            }
        }, ticks);
    }
}
