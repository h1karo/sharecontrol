// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.Arrays;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

final class MiningScenario implements Listener {
    private final BlockFixture fixture;
    private final Runnable next;
    private Block cancelledBreak;
    private Block cancelledPlace;
    private Block miningControl;
    private int controlDiamonds, builderDiamonds;
    private int controlXp;
    private int builderControlXp;
    private int spawnedDiamonds;
    private int spawnedXp;
    private int controlEventXp = -1;
    private boolean markedChunkUnloaded;
    private boolean markedReadback;
    private byte[] originalMark;

    MiningScenario(BlockFixture fixture, Runnable next) {
        this.fixture = fixture;
        this.next = next;
    }

    private Block ore(int x) {
        return fixture.block(4096 + x, 4104);
    }

    private void stand(Player player, int x, int z) {
        fixture.check(player.teleport(new Location(fixture.world, x + .5, 202, z + .5)), "teleport " + player.getName());
    }

    // The placement is a public event fixture. Mining below uses Player.breakBlock.
    private void place(Block target, Material material) {
        target.setType(Material.AIR, false);
        var previous = target.getState();
        target.setType(material, false);
        var event = new BlockPlaceEvent(target, previous, target.getRelative(BlockFace.DOWN),
            new ItemStack(material), fixture.builder, true, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled() || !event.canBuild()) {
            previous.update(true, false);
        }

        if (target.equals(cancelledPlace)) {
            fixture.check(event.isCancelled(), "external placement cancelled");
        } else {
            fixture.check(!event.isCancelled() && target.getType() == material, "placement event accepted " + target.getX());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void cancelPlacement(BlockPlaceEvent event) {
        if (event.getBlock().equals(cancelledPlace)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void cancelMining(BlockBreakEvent event) {
        if (event.getBlock().equals(cancelledBreak)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeMining(BlockBreakEvent event) {
        if (event.getBlock().equals(miningControl)) {
            controlEventXp = event.getExpToDrop();
            fixture.plugin.getLogger().info("BLOCK CONTROL event cancelled=" + event.isCancelled()
                + " dropItems=" + event.isDropItems() + " expToDrop=" + controlEventXp
                + " tool=" + event.getPlayer().getInventory().getItemInMainHand());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void observeItem(ItemSpawnEvent event) {
        if (miningControl != null && event.getLocation().getWorld() == fixture.world
            && event.getLocation().distanceSquared(miningControl.getLocation()) < 64
            && event.getEntity().getItemStack().getType() == Material.DIAMOND) {
            spawnedDiamonds += event.getEntity().getItemStack().getAmount();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void observeExperience(EntitySpawnEvent event) {
        if (miningControl != null && event.getEntity() instanceof ExperienceOrb orb && event.getLocation().getWorld() == fixture.world
            && event.getLocation().distanceSquared(miningControl.getLocation()) < 64) {
            spawnedXp += orb.getExperience();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeUnload(ChunkUnloadEvent event) {
        if (event.getWorld() != fixture.world) {
            return;
        }

        int x = event.getChunk().getX();
        int z = event.getChunk().getZ();
        if (x == 256 && z == 256) {
            markedChunkUnloaded = true;
            fixture.plugin.getLogger().info("BLOCK UNLOAD marked chunk save=" + event.isSaveChunk());
        }
    }

    private int diamonds(Player player) {
        return player.getInventory().all(Material.DIAMOND).values().stream().mapToInt(ItemStack::getAmount).sum();
    }

    private void beginControl(Block target) {
        miningControl = target;
        controlDiamonds = diamonds(fixture.miner);
        builderDiamonds = diamonds(fixture.builder);
        controlXp = fixture.miner.calculateTotalExperiencePoints();
        builderControlXp = fixture.builder.calculateTotalExperiencePoints();
        spawnedDiamonds = 0;
        spawnedXp = 0;
        controlEventXp = -1;
        fixture.plugin.getLogger().info("BLOCK CONTROL before tool=" + fixture.miner.getInventory().getItemInMainHand()
            + " inventory_diamonds=" + controlDiamonds + " player_xp=" + controlXp
            + " builder_xp=" + builderControlXp + " world_diamonds=" + fixture.itemCount(target, Material.DIAMOND)
            + " world_xp=" + controlWorldXp(target));
        fixture.check(controlWorldXp(target) == 0, "mining control starts without nearby experience");
    }

    private void verifyControl(Block target, String phase) {
        int worldDiamonds = fixture.itemCount(target, Material.DIAMOND);
        int worldXp = controlWorldXp(target);
        int inventoryDelta = diamonds(fixture.miner) - controlDiamonds;
        int xpDelta = fixture.miner.calculateTotalExperiencePoints() - controlXp;
        int builderDelta = fixture.builder.calculateTotalExperiencePoints() - builderControlXp;
        fixture.plugin.getLogger().info("BLOCK CONTROL " + phase + " after tool=" + fixture.miner.getInventory().getItemInMainHand()
            + " world_diamonds=" + worldDiamonds + " inventory_delta=" + inventoryDelta
            + " world_xp=" + worldXp + " miner_xp_delta=" + xpDelta + " builder_xp_delta=" + builderDelta
            + " spawned_diamonds=" + spawnedDiamonds + " spawned_xp=" + spawnedXp
            + " event_xp=" + controlEventXp);
        fixture.check(worldDiamonds + inventoryDelta == 1 && spawnedDiamonds == 1,
            "ordinary ore yields one diamond " + phase);
        // One orb may represent multiple awards. Require collection before comparing balances.
        fixture.check(fixture.world.getEntitiesByClass(ExperienceOrb.class).isEmpty() && controlEventXp > 0 &&
            xpDelta + builderDelta == controlEventXp,
            "ordinary ore experience balances in world and both players " + phase);
        miningControl = null;
    }

    private int controlWorldXp(Block block) {
        return fixture.world.getNearbyEntities(block.getLocation().add(.5, .5, .5), 16, 16, 16).stream()
            .filter(entity -> entity instanceof ExperienceOrb)
            .mapToInt(entity -> ((ExperienceOrb) entity).getExperience()).sum();
    }

    void preparePlacement() {
        fixture.world.setChunkForceLoaded(256, 256, true);
        fixture.modes(GameMode.CREATIVE, GameMode.SURVIVAL);
        stand(fixture.builder, 4104, 4104);
        stand(fixture.miner, 4104, 4104);
        fixture.later(20, () -> {
            for (int x = 4096; x <= 4114; x++) {
                for (int z = 4096; z <= 4116; z++) {
                    fixture.world.getBlockAt(x, 199, z).setType(Material.STONE, false);
                }
            }

            ore(3).setType(Material.STONE, false);
            place(ore(4), Material.STONE);
            place(ore(5), Material.DIAMOND_ORE);
            place(ore(6), Material.DIAMOND_ORE);
            place(ore(7), Material.DIAMOND_ORE);
            cancelledPlace = ore(8);
            place(cancelledPlace, Material.DIAMOND_ORE);
            cancelledPlace = null;
            ore(9).setType(Material.DIAMOND_ORE, false);
            ore(10).setType(Material.DIAMOND_ORE, false);
            fixture.later(10, this::protectMining);
        });
    }

    private void protectMining() {
        for (int x = 5; x <= 7; x++) {
            fixture.check(fixture.builder.getUniqueId().equals(fixture.builderId(ore(x))),
                "placement records builder " + x);
        }

        fixture.check(fixture.mark(ore(8)) == null && ore(8).getType().isAir(), "cancelled placement leaves no mark");
        fixture.miner.addAttachment(fixture.plugin, "sharecontrol.bypass.protected-break", false);
        fixture.miner.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
        fixture.world.getBlockAt(4108, 199, 4110).setType(Material.STONE, false);
        stand(fixture.miner, 4108, 4110);
        fixture.check(fixture.builder.teleport(fixture.world.getSpawnLocation()), "builder moved away from mining control");
        fixture.check(!fixture.miner.breakBlock(ore(4)) && ore(4).getType() == Material.STONE &&
            fixture.builder.getUniqueId().equals(fixture.builderId(ore(4))), "protected stone and builder retained");
        fixture.check(fixture.mark(ore(3)) == null && ore(3).getType() == Material.STONE, "ordinary stone has no mark");
        fixture.check(!fixture.miner.breakBlock(ore(5)), "other Survival player denied protected ore");
        fixture.check(ore(5).getType() == Material.DIAMOND_ORE && fixture.builderId(ore(5)) != null,
            "protected ore and mark retained");
        cancelledBreak = ore(10);
        fixture.check(!fixture.miner.breakBlock(cancelledBreak), "external cancellation denied ordinary ore");
        fixture.check(cancelledBreak.getType() == Material.DIAMOND_ORE && fixture.mark(cancelledBreak) == null,
            "cancelled ordinary ore remains unmarked");
        cancelledBreak = null;
        beginControl(ore(9));
        fixture.check(fixture.miner.breakBlock(ore(9)), "ordinary ore broken by Survival");
        fixture.check(fixture.miner.teleport(ore(9).getLocation().add(.5, .1, .5)), "miner collects protect control");
        fixture.later(60, () -> {
            fixture.check(ore(9).getType().isAir(), "ordinary ore removed");
            verifyControl(ore(9), "protect");
            originalMark = fixture.mark(ore(5));
            fixture.check(originalMark != null, "marked record captured before unload");
            fixture.world.setChunkForceLoaded(256, 256, false);
            fixture.returnToSpawn();
            fixture.later(100, () -> unloadMarked(0));
        });
    }

    private void unloadMarked(int attempt) {
        fixture.check(!fixture.world.isChunkForceLoaded(256, 256), "marked chunk force ticket released");
        if (fixture.world.isChunkLoaded(256, 256)) {
            boolean requested = fixture.world.unloadChunkRequest(256, 256);
            fixture.plugin.getLogger().info("BLOCK UNLOAD marked request=" + requested + " attempt=" + attempt
                + " tickets=" + fixture.world.getPluginChunkTickets(256, 256).size());
            if (attempt >= 10) {
                throw new AssertionError("marked chunk remained loaded");
            }

            fixture.later(20, () -> unloadMarked(attempt + 1));
            return;
        }

        fixture.check(markedChunkUnloaded, "marked chunk emitted unload event");
        fixture.check(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "minecraft:save-all flush"),
            "world save and flush accepted");
        if (!markedReadback) {
            markedReadback = true;
            markedChunkUnloaded = false;
            fixture.world.getChunkAt(256, 256);
            fixture.check(fixture.builder.getUniqueId().equals(fixture.builderId(ore(4))), "stone builder read back after unload");
            fixture.check(Arrays.equals(originalMark, fixture.mark(ore(5))), "marked record read back after unload");
            fixture.later(40, () -> unloadMarked(0));
            return;
        }

        next.run();
    }

    private void checkModeration(Block stone) {
        Player player = fixture.miner;
        Location aim = new Location(fixture.world, stone.getX() + .5, 199, 4101);
        aim.setDirection(stone.getLocation().add(.5, .5, .5).toVector()
            .subtract(aim.clone().add(0, player.getEyeHeight(), 0).toVector()));
        fixture.check(player.teleport(aim) && stone.equals(player.getTargetBlockExact(5))
            && fixture.mark(stone) == null, "aimed at ordinary stone");
        var grants = player.addAttachment(fixture.plugin);
        try {
            grants.setPermission("sharecontrol.command.mark", true);
            grants.setPermission("sharecontrol.command.unmark", true);
            for (String root : new String[]{"sc", "sharecontrol"}) {
                fixture.check(player.performCommand(root + " mark")
                    && player.getUniqueId().equals(fixture.builderId(stone)), root + " mark records actor");
                byte[] written = fixture.mark(stone);
                grants.setPermission("sharecontrol.command.inspect", false);
                fixture.check(!player.hasPermission("sharecontrol.command.inspect")
                    && player.performCommand(root + " inspect")
                    && Arrays.equals(written, fixture.mark(stone)), root + " denied inspect preserves mark");
                grants.setPermission("sharecontrol.command.inspect", true);
                fixture.check(player.performCommand(root + " inspect")
                    && Arrays.equals(written, fixture.mark(stone)), root + " inspect preserves mark");
                fixture.check(player.performCommand(root + " mark")
                    && Arrays.equals(written, fixture.mark(stone)), root + " repeat mark preserves revision");
                fixture.check(player.performCommand(root + " unmark") && fixture.mark(stone) == null,
                    root + " unmark removes record");
                fixture.check(player.performCommand(root + " unmark") && fixture.mark(stone) == null,
                    root + " repeat unmark retains absence");
            }
        } finally {
            player.removeAttachment(grants);
        }
    }

    void prepareMining(java.util.function.Consumer<Block> checkProbes) {
        fixture.modes(GameMode.SURVIVAL, GameMode.SURVIVAL);
        stand(fixture.builder, 30, 30);
        stand(fixture.miner, 30, 30);
        fixture.later(20, () -> {
            fixture.check(fixture.builder.getUniqueId().equals(fixture.builderId(ore(4))), "stone builder survives saved restart");
            fixture.check(fixture.builder.getUniqueId().equals(fixture.builderId(ore(5))), "builder mark survives saved restart");
            fixture.miner.addAttachment(fixture.plugin, "sharecontrol.bypass.protected-break", false);
            fixture.miner.addAttachment(fixture.plugin, "sharecontrol.command.inspect", true);
            fixture.miner.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
            checkModeration(ore(3));
            Location eye = new Location(fixture.world, 4101.5, 199, 4101);
            eye.setDirection(ore(5).getLocation().add(.5, .5, .5).toVector()
                .subtract(eye.clone().add(0, fixture.miner.getEyeHeight(), 0).toVector()));
            fixture.check(fixture.miner.teleport(eye), "miner aimed at persisted mark");
            fixture.check(fixture.miner.performCommand("sc inspect"), "real player dispatched inspect");
            checkProbes.accept(ore(5));

            stand(fixture.miner, 4108, 4110);
            beginControl(ore(5));
            fixture.check(fixture.world.getEntitiesByClass(Item.class).isEmpty(), "dismantle starts with no ground items");
            fixture.check(fixture.miner.breakBlock(ore(5)), "dismantle accepts marked ore");
            cancelledBreak = ore(6);
            fixture.check(!fixture.miner.breakBlock(cancelledBreak), "external cancellation denies marked ore");
            cancelledBreak = null;
            fixture.later(10, () -> {
                fixture.check(ore(5).getType().isAir() && fixture.mark(ore(5)) == null,
                    "dismantled ore and mark removed");
                int minerDelta = diamonds(fixture.miner) - controlDiamonds;
                int builderDelta = diamonds(fixture.builder) - builderDiamonds;
                int minerXpDelta = fixture.miner.calculateTotalExperiencePoints() - controlXp;
                int builderXpDelta = fixture.builder.calculateTotalExperiencePoints() - builderControlXp;
                int worldItems = fixture.world.getEntitiesByClass(Item.class).size();
                int worldXp = fixture.world.getEntitiesByClass(ExperienceOrb.class).stream()
                    .mapToInt(ExperienceOrb::getExperience).sum();
                fixture.plugin.getLogger().info("BLOCK ZERO world_items=" + worldItems + " world_xp=" + worldXp +
                    " diamonds=" + minerDelta + "/" + builderDelta + " xp=" + minerXpDelta + "/" + builderXpDelta +
                    " spawned_diamonds=" + spawnedDiamonds + " spawned_xp=" + spawnedXp + " event_xp=" + controlEventXp);
                fixture.check(worldItems == 0 && worldXp == 0 && minerDelta == 0 && builderDelta == 0 &&
                    minerXpDelta == 0 && builderXpDelta == 0 && spawnedDiamonds == 0 && spawnedXp == 0 &&
                    controlEventXp == 0, "dismantled ore yields no resources");
                fixture.check(ore(6).getType() == Material.DIAMOND_ORE && fixture.builderId(ore(6)) != null,
                    "externally cancelled marked ore retains mark");
                mineStone();
            });
        });
    }

    private int cobblestone() {
        int count = fixture.world.getEntitiesByClass(Item.class).stream().map(Item::getItemStack)
            .filter(stack -> stack.getType() == Material.COBBLESTONE).mapToInt(ItemStack::getAmount).sum();
        for (Player actor : new Player[] {fixture.builder, fixture.miner}) {
            count += actor.getInventory().all(Material.COBBLESTONE).values().stream()
                .mapToInt(ItemStack::getAmount).sum();
        }

        return count;
    }

    private void mineStone() {
        int before = cobblestone();
        beginControl(ore(4));
        fixture.check(fixture.miner.breakBlock(ore(4)), "marked stone dismantled");
        fixture.later(10, () -> {
            fixture.check(ore(4).getType().isAir() && fixture.mark(ore(4)) == null &&
                fixture.world.getEntitiesByClass(Item.class).isEmpty() && cobblestone() == before &&
                fixture.world.getEntitiesByClass(ExperienceOrb.class).isEmpty() && controlEventXp == 0 && spawnedXp == 0 &&
                fixture.miner.calculateTotalExperiencePoints() == controlXp &&
                fixture.builder.calculateTotalExperiencePoints() == builderControlXp, "stone dismantled without items or XP");
            fixture.check(fixture.mark(ore(3)) == null && ore(3).getType() == Material.STONE &&
                fixture.miner.getInventory().getItemInMainHand().getType() == Material.IRON_PICKAXE &&
                fixture.miner.breakBlock(ore(3)), "ordinary stone mined with the same pickaxe");
            fixture.later(10, () -> {
                fixture.check(ore(3).getType().isAir() && cobblestone() == before + 1,
                    "ordinary stone yields exactly one cobblestone");
                fixture.plugin.getLogger().info("BLOCK STONE marked=0 ordinary=1 cobblestone_before=" + before +
                    " cobblestone_after=" + cobblestone());
                beginControl(ore(10));
                fixture.check(fixture.miner.breakBlock(ore(10)), "ordinary control remains mineable");
                fixture.check(fixture.miner.teleport(ore(10).getLocation().add(.5, .1, .5)), "miner collects dismantle control");
                fixture.later(60, () -> {
                    verifyControl(ore(10), "dismantle");
                    next.run();
                });
            });
        });
    }
}
