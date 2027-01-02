// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import static org.bukkit.persistence.PersistentDataType.BYTE_ARRAY;

/** Exercise Paper's real receiver and detached context before the other placement trials. */
final class BedPlacementVeto extends NativeBedUse {
    private enum Trial {
        RECEIVER, HIGH_CANCEL, HIGH_BUILD, HIGH_REPLACED, HIGH_MARK, EARLY, EARLY_BUILD,
        LATE, BUILD, COMMIT, REOPEN, RETRY, REPLACED, MARK_CHANGED,
        COPY_EARLY, COPY_LATE, COPY_BUILD, SINGLE, COPY_SINGLE, RESIZED, COMPONENT, TAGGED, HOTBAR, CLEARED
    }
    private final Runnable next;
    private Trial trial;
    private BlockMultiPlaceEvent request;
    private ItemStack context;
    private NamespacedKey debit;
    private byte[] evidence;
    private byte[] replacementMark;
    private final List<Trial> failures = new ArrayList<>();

    BedPlacementVeto(JavaPlugin plugin, Player player, Runnable next) {
        super(plugin, player, player.getWorld());
        this.next = next;
    }

    void start() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        int owner = -1, probe = -1;
        var listeners = BlockPlaceEvent.getHandlerList().getRegisteredListeners();
        for (int i = 0; i < listeners.length; i++) {
            var listener = listeners[i];
            if (listener.getPriority() != EventPriority.MONITOR) continue;
            if (listener.getPlugin().getName().equals("ShareControl")) owner = i;
            if (listener.getListener() == this && probe < 0) probe = i;
        }
        check(owner >= 0 && probe > owner, "late listener after ShareControl");
        nativeFoot = world.getBlockAt(15, 91, 8);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) {
            block.getChunk().addPluginChunkTicket(plugin);
            block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        }
        world.getBlockAt(14, 90, 7).setType(Material.STONE, false);
        check(player.teleport(new Location(world, 14.5, 91, 7.5)), "nearby player");
        later(4, () -> use(Trial.RECEIVER));
    }

    private void use(Trial current) {
        trial = current;
        request = null;
        context = null;
        player.getInventory().clear();
        player.getInventory().setHeldItemSlot(0);
        check(records(player).isEmpty() && records(world).isEmpty(), "clean refund state");
        nativeFoot.setType(Material.AIR, false);
        nativeHead.setType(Material.AIR, false);
        useBed(ItemStack.of(Material.WHITE_BED));
        boolean buildDenied = trial == Trial.BUILD || trial == Trial.COPY_BUILD ||
            trial == Trial.EARLY_BUILD || trial == Trial.HIGH_BUILD;
        check(request != null && request.canBuild() != buildDenied &&
            request.isCancelled() == (!buildDenied && !accepted()), "final dispatch " + trial);
        var keys = records(player);
        int expectedKeys = trial == Trial.RECEIVER || copied() || trial == Trial.CLEARED ? 0 : 1;
        if (keys.size() != expectedKeys || !records(world).isEmpty()) failures.add(trial);
        debit = keys.isEmpty() ? null : keys.getFirst();
        if (debit != null) {
            evidence = player.getPersistentDataContainer().get(debit, BYTE_ARRAY);
            check(debit.getKey().startsWith("bed_refund_debit_") && evidence != null, "recorded debit");
        }
        int immediate = switch (trial) {
            case SINGLE, COMPONENT, CLEARED -> 0;
            case COPY_EARLY, COPY_LATE, COPY_BUILD, RESIZED -> 2;
            default -> 1;
        };
        check(balance("immediate", false) == immediate, "post-use balance " + trial);
        if (observeContext()) {
            check(context != null && context.getAmount() == (trial == Trial.RESIZED ? 2 : initialCount() - 1),
                "Paper consumed from the observed context " + trial);
        }
        if (trial == Trial.RETRY) interruptPublication();
        if (trial == Trial.REPLACED || trial == Trial.HIGH_REPLACED) nativeHead.setType(Material.STONE, false);
        if (changedMark()) {
            markSupport(nativeFoot);
            replacementMark = mark(nativeFoot);
            check(replacementMark != null, "injected record");
        }
        later(copied() ? 1 : 4, () -> {
            verify("settled");
            // Keep the shared actor online for offline settlement. Cross a full queue retry interval
            // for the late vetoes, blocked publication and both sides of the early cancellation guard.
            int delay = switch (trial) {
                case HIGH_CANCEL, HIGH_MARK, LATE, BUILD, RETRY, REPLACED -> 22;
                default -> 2;
            };
            later(delay, this::finish);
        });
    }

    private void interruptPublication() {
        var key = NamespacedKey.fromString(debit.toString().replace("_debit_", "_rollback_"));
        var data = world.getPersistentDataContainer();
        byte[] conflict = {99};
        data.set(key, BYTE_ARRAY, conflict);
        later(2, () -> {
            check(balance("blocked", false) == 1 && records(player).equals(List.of(debit)), "no premature credit");
            check(records(world).equals(List.of(key)) && Arrays.equals(data.get(key, BYTE_ARRAY), conflict),
                "conflicting rollback preserved");
            data.remove(key);
            // The rollback was already confirmed. Only publication may retry now.
            nativeHead.setType(Material.STONE, false);
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void substitute(PlayerInteractEvent event) {
        if (event.getPlayer() == player && trial != Trial.RECEIVER &&
            nativeFoot.getRelative(BlockFace.DOWN).equals(event.getClickedBlock())) {
            check(event.getMaterial() == Material.WHITE_BED, "original receiver");
            player.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND, initialCount()));
        }
    }

    private boolean copied() {
        return switch (trial) {
            case COPY_EARLY, COPY_LATE, COPY_BUILD, COPY_SINGLE -> true;
            default -> false;
        };
    }

    private boolean observeContext() {
        return switch (trial) {
            case SINGLE, RESIZED, COMPONENT, TAGGED, HOTBAR, CLEARED -> true;
            default -> copied();
        };
    }

    private int initialCount() {
        return switch (trial) {
            case SINGLE, COPY_SINGLE, COMPONENT, CLEARED -> 1;
            default -> 2;
        };
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void beforeObservation(GenericGameEvent event) {
        if (event.getEntity() != player || event.getEvent() != GameEvent.BLOCK_PLACE) return;
        if (!observeContext()) return;
        check(context == null && !event.isAsynchronous(), "one synchronous placement");
        context = player.getInventory().getItemInMainHand();
        check(context.equals(ItemStack.of(Material.DIAMOND, initialCount())), "before consumption");
        if (trial == Trial.COPY_EARLY) player.getInventory().setItemInMainHand(context.clone());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterObservation(GenericGameEvent event) {
        if (event.getEntity() != player || event.getEvent() != GameEvent.BLOCK_PLACE || !observeContext()) return;
        var listeners = event.getHandlers().getRegisteredListeners();
        int owner = -1, probe = -1;
        for (int i = 0; i < listeners.length; i++) {
            var listener = listeners[i];
            if (listener.getPriority() != EventPriority.MONITOR) continue;
            if (listener.getPlugin().getName().equals("ShareControl")) owner = i;
            if (listener.getListener() == this) probe = i;
        }
        check(owner >= 0 && probe > owner, "consumption observer before edit");
        switch (trial) {
            case COPY_LATE, COPY_BUILD, COPY_SINGLE -> player.getInventory().setItemInMainHand(context.clone());
            case RESIZED -> context.setAmount(3);
            case CLEARED -> context.setAmount(0);
            case COMPONENT, TAGGED -> context.editMeta(meta -> meta.setMaxStackSize(8));
            case HOTBAR -> player.getInventory().setHeldItemSlot(2);
            default -> { }
        }
    }

    @EventHandler
    public void vibration(BlockReceiveGameEvent event) {
        if (event.getEntity() == player && event.getEvent() == GameEvent.BLOCK_PLACE && observeContext()) {
            throw new AssertionError("unexpected later observation");
        }
    }

    private boolean cancelledBeforePreparation() {
        return trial == Trial.HIGH_CANCEL || trial == Trial.HIGH_REPLACED || trial == Trial.HIGH_MARK;
    }

    private boolean changedMark() {
        return trial == Trial.HIGH_MARK || trial == Trial.MARK_CHANGED;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void beforePreparation(BlockMultiPlaceEvent event) {
        if (!event.getBlock().equals(nativeFoot)) return;
        check(!event.isCancelled() && event.canBuild(), "initial event");
        if (cancelledBeforePreparation()) event.setCancelled(true);
        if (trial == Trial.HIGH_BUILD) event.setBuild(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void afterPreparation(BlockMultiPlaceEvent event) {
        if (!event.getBlock().equals(nativeFoot)) return;
        check(event.isCancelled() == cancelledBeforePreparation() &&
            event.canBuild() == (trial != Trial.HIGH_BUILD), "HIGH verdict");
        if (trial == Trial.EARLY || trial == Trial.REOPEN) event.setCancelled(true);
        if (trial == Trial.EARLY_BUILD) event.setBuild(false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void late(BlockMultiPlaceEvent event) {
        if (!event.getBlock().equals(nativeFoot)) return;
        checkPair();
        boolean cancelled = cancelledBeforePreparation() || trial == Trial.EARLY || trial == Trial.REOPEN;
        boolean denied = trial == Trial.HIGH_BUILD || trial == Trial.EARLY_BUILD;
        check(event.isCancelled() == cancelled && event.canBuild() != denied, "before late veto");
        request = event;
        switch (trial) {
            case BUILD, COPY_BUILD -> event.setBuild(false);
            case REOPEN -> event.setCancelled(false);
            case RECEIVER, LATE, RETRY, REPLACED, MARK_CHANGED, SINGLE, COPY_SINGLE,
                 COPY_EARLY, COPY_LATE, RESIZED, COMPONENT, TAGGED, HOTBAR, CLEARED -> event.setCancelled(true);
            default -> { }
        }
    }

    private List<NamespacedKey> records(org.bukkit.persistence.PersistentDataHolder holder) {
        return holder.getPersistentDataContainer().getKeys().stream()
            .filter(key -> key.toString().startsWith("sharecontrol:bed_refund_")).toList();
    }

    private boolean accepted() {
        return trial == Trial.COMMIT || trial == Trial.REOPEN;
    }

    private int balance(String stage, boolean afterDispatch) {
        boolean stone = trial == Trial.HIGH_REPLACED || trial == Trial.REPLACED || trial == Trial.RETRY;
        boolean replaced = afterDispatch && stone;
        if (accepted()) checkPair();
        else check(nativeFoot.isEmpty() && nativeHead.getType() == (replaced ? Material.STONE : Material.AIR),
            "restored pair or preserved replacement");
        var expectedMark = afterDispatch && changedMark() ? replacementMark : null;
        check(Arrays.equals(mark(nativeFoot), expectedMark) && mark(nativeHead) == null, "preserved target marks");
        check(world.getEntitiesByClass(Item.class).isEmpty() && player.getItemOnCursor().isEmpty(), "no extra item");
        var items = Arrays.stream(player.getInventory().getContents()).filter(i -> i != null && !i.isEmpty()).toList();
        if (items.isEmpty()) {
            plugin.getLogger().info("BED VETO " + trial + " " + stage + " empty player=" + records(player)
                + " world=" + records(world) + " blocks=" + nativeFoot.getType() + "/" + nativeHead.getType());
            return 0;
        }
        check(items.size() == 1, "single stack");
        var stack = items.getFirst();
        var expected = ItemStack.of(trial == Trial.RECEIVER ? Material.WHITE_BED : Material.DIAMOND);
        if (trial == Trial.COMPONENT || trial == Trial.TAGGED) expected.editMeta(meta -> meta.setMaxStackSize(8));
        if (trial == Trial.HOTBAR) {
            check(player.getInventory().getHeldItemSlot() == 2 && stack.equals(player.getInventory().getItem(0)),
                "original hotbar slot");
        }
        check(stack.asOne().equals(expected), "matching item " + trial);
        plugin.getLogger().info("BED VETO " + trial + " " + stage + " " + stack + " player=" + records(player)
            + " world=" + records(world) + " blocks=" + nativeFoot.getType() + "/" + nativeHead.getType());
        return stack.getAmount();
    }

    private void verify(String stage) {
        boolean conflict = trial == Trial.HIGH_REPLACED || trial == Trial.REPLACED || changedMark();
        int expected = trial == Trial.RECEIVER || accepted() || conflict ? 1 : initialCount();
        if (trial == Trial.RESIZED) expected = 3;
        if (trial == Trial.CLEARED) expected = 0;
        int amount = balance(stage, true);
        var keys = records(player);
        if (amount != expected || !records(world).isEmpty() || keys.size() != (conflict ? 1 : 0)) failures.add(trial);
        if (!keys.isEmpty()) {
            check(keys.equals(List.of(debit)) &&
                Arrays.equals(evidence, player.getPersistentDataContainer().get(debit, BYTE_ARRAY)), "original evidence");
        }
    }

    private void finish() {
        verify("rechecked");
        // Isolate the next trial from this fixture's deliberately unresolved debit.
        if (debit != null) player.getPersistentDataContainer().remove(debit);
        if (changedMark()) nativeFoot.getChunk().getPersistentDataContainer().remove(BlockMarkFixture.key(nativeFoot));
        int index = trial.ordinal() + 1;
        if (index < Trial.values().length) {
            use(Trial.values()[index]);
            return;
        }
        player.getInventory().setHeldItemSlot(0);
        HandlerList.unregisterAll(this);
        check(failures.isEmpty(), "unexpected bed balances " + failures);
        plugin.getLogger().info("BED PASS native placement veto balances");
        next.run();
    }
}
