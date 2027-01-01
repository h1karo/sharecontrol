// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.function.Consumer;

final class BedBreaks extends NativeBedUse {
    private final Runnable next;

    BedBreaks(JavaPlugin plugin, Player player, World world, Runnable next) {
        super(plugin, player, world);
        this.next = next;
    }

    private boolean placing, released, dismantling;
    private ProfileInventoryUses inventoryUses;

    @EventHandler(priority = EventPriority.LOW)
    public void afterProfileRelease(ServerTickEndEvent event) {
        if (placing) {
            released = !inventoryUses.contains(player) && mark(nativeFoot) == null && mark(nativeHead) == null;
            placing = false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterDismantling(ServerTickEndEvent event) {
        if (dismantling) {
            dismantling = false;
            cleared = nativeFoot.getType().isAir() && nativeHead.getType().isAir()
                && mark(nativeFoot) == null && mark(nativeHead) == null;
        }
    }

    private boolean cleared;
    private boolean cancelBreak;
    private byte[] refillMark;
    private enum Attempt { FOOT, HEAD, REFILL }
    private Attempt attempt;

    void start() {
        creativeBed(Attempt.FOOT, this::checkPermissionRollback);
    }

    private void creativeBed(Attempt attempt, Consumer<byte[]> onSurvival) {
        this.attempt = attempt;
        nativeFoot = world.getBlockAt(12, 91, 4);
        nativeHead = nativeFoot.getRelative(BlockFace.EAST);
        for (var block : List.of(nativeFoot, nativeHead)) block.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        player.setGameMode(GameMode.CREATIVE);
        later(5, () -> place(onSurvival));
    }

    private void place(Consumer<byte[]> onSurvival) {
        check(player.getGameMode() == GameMode.CREATIVE, "Creative builder ready");
        inventoryUses = Arrays.stream(ServerTickEndEvent.getHandlerList().getRegisteredListeners())
            .map(r -> r.getListener()).filter(ProfileInventoryUses.class::isInstance)
            .map(ProfileInventoryUses.class::cast).findFirst().orElseThrow();
        useBed(ItemStack.of(Material.WHITE_BED));
        check(inventoryUses.contains(player), "placement holds profile before tick end");
        placing = true;
        released = false;
        later(5, () -> returnToSurvival(onSurvival));
    }

    private void returnToSurvival(Consumer<byte[]> onSurvival) {
        checkPair();
        check(released, "profile released at LOW before placement marks");
        plugin.getLogger().info("BED PASS profile released at LOW before placement marks");
        var record = mark(nativeFoot);
        check(record != null && ByteBuffer.wrap(record).getInt(4) == 2 &&
            Arrays.equals(record, mark(nativeHead)), "shared revision on both halves");
        player.setGameMode(GameMode.SURVIVAL);
        later(5, () -> onSurvival.accept(record));
    }

    // Dispatch a break without Paper's removal callback. Permission resolution can change the world.
    private void checkPermissionRollback(byte[] record) {
        Player actor = (Player) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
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
            plugin.getLogger().info("BED PASS unconfirmed removal restores pre-permission pair");
            mineBed(record);
        });
    }

    private void mineBed(byte[] record) {
        var target = attempt == Attempt.HEAD ? nativeHead : nativeFoot;
        check(player.getGameMode() == GameMode.SURVIVAL && player.getInventory().isEmpty(), "empty Survival profile");
        int xp = player.calculateTotalExperiencePoints();
        check(!player.breakBlock(target), "protected half denied");
        later(5, () -> {
            checkPair();
            check(Arrays.equals(record, mark(nativeFoot)) && Arrays.equals(record, mark(nativeHead)), "denial preserves pair");
            var grant = player.addAttachment(plugin, "sharecontrol.bypass.protected-break", true);
            cancelBreak = true;
            check(!player.breakBlock(target) && !cancelBreak, "later plugin cancels permitted break");
            later(5, () -> {
                checkPair();
                check(Arrays.equals(record, mark(nativeFoot)) && Arrays.equals(record, mark(nativeHead)), "cancelled marks");
                check(player.getInventory().isEmpty() && player.calculateTotalExperiencePoints() == xp, "cancelled rewards");
                finishBreak(target, grant, xp, record);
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
                             byte[] record) {
        check(player.breakBlock(target), "bypass permits removal");
        if (attempt != Attempt.REFILL) {
            dismantling = true;
            cleared = false;
        }
        player.removeAttachment(grant);
        later(20, () -> {
            if (attempt == Attempt.REFILL) {
                check(nativeFoot.getType().isAir() && mark(nativeFoot) == null, "dismantled foot cleared");
                check(nativeHead.getType() == Material.STONE && refillMark != null &&
                    Arrays.equals(refillMark, mark(nativeHead)), "refill and new mark preserved");
            } else {
                check(cleared, "both marks cleared at first tick end");
                plugin.getLogger().info("BED PASS dismantled by first MONITOR " + attempt);
                check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "both halves removed");
                check(mark(nativeFoot) == null && mark(nativeHead) == null, "both records cleared");
            }
            check(player.getInventory().isEmpty() && player.calculateTotalExperiencePoints() == xp &&
                world.getEntitiesByClass(Item.class).isEmpty() &&
                world.getEntitiesByClass(ExperienceOrb.class).isEmpty(), "no rewards after dismantle");
            plugin.getLogger().info("BED NATIVE dismantled head=" + (attempt == Attempt.HEAD) + " record=" + HexFormat.of().formatHex(record));
            switch (attempt) {
                case FOOT -> creativeBed(Attempt.HEAD, this::mineBed);
                case HEAD -> creativeBed(Attempt.REFILL, this::mineBed);
                case REFILL -> {
                    plugin.getLogger().info("BED PASS late cancellation and marked refill after dismantle");
                    plugin.getLogger().info("BED PASS native placement and bypass on both halves");
                    next.run();
                }
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void refill(BlockDropItemEvent event) {
        if (attempt == Attempt.REFILL && event.getBlock().equals(nativeFoot)) {
            check(nativeFoot.getType().isAir() && nativeHead.getType().isAir(), "removed pair before refill");
            nativeHead.setType(Material.STONE, false);
            markSupport(nativeHead);
            refillMark = mark(nativeHead);
        }
    }
}
