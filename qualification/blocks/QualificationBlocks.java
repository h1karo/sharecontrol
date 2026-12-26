// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable Paper qualification fixture. All server access uses public Paper APIs. */
public final class QualificationBlocks extends JavaPlugin implements Listener {
    private World world;
    private Player builder;
    private Player miner;
    private Block cancelledBreak;
    private Block cancelledPlace;
    private int checks;
    private int observedPistons;
    private int observedBlasts;
    private Block watchedPiston;
    private Block watchedCrossPiston;
    private boolean crossCancelled;
    private boolean protectPhase;
    private final Set<Long> forcedChunks = new LinkedHashSet<>();
    private int benchmarkOrdinaryBytes;
    private int benchmarkDenseBytes;
    private long benchmarkMarks;
    private int stableDenseBytes;
    private Map<String, String> stableDenseMarks;
    private Block watchedBlastA;
    private Block watchedBlastB;
    private boolean mixedBlast;
    private boolean cancelBlast;
    private int blastSource;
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
    private int unload32;
    private int unload33;
    private int unload35;

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        Bukkit.getPluginManager().registerEvents(this, this);
        later(10, () -> awaitActors(0));
    }

    @Override public void onDisable() {
        if (world != null) releaseForcedChunks();
    }

    private void later(int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                action.run();
            } catch (Throwable failure) {
                getLogger().log(Level.SEVERE, "BLOCK QUALIFICATION FAIL", failure);
                Bukkit.shutdown();
            }
        }, ticks);
    }

    private void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks++;
        getLogger().info("BLOCK PASS " + description);
    }

    private void awaitActors(int attempts) {
        builder = Bukkit.getPlayerExact("PlanEight");
        miner = Bukkit.getPlayerExact("ObserverNine");
        if (builder == null || miner == null) {
            if (attempts >= 120) throw new AssertionError("both test actors must join");
            later(10, () -> awaitActors(attempts + 1));
            return;
        }
        String phase;
        try {
            phase = Files.readString(Path.of("phase")).trim();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        switch (phase) {
            case "protect" -> preparePlacement();
            case "dismantle" -> prepareMining();
            case "baseline", "performance" -> preparePerformance(phase);
            default -> throw new AssertionError("unknown phase " + phase);
        }
    }

    private Block block(int x, int z) {
        return world.getBlockAt(x, 200, z);
    }

    private Block ore(int x) {
        return block(4096 + x, 4104);
    }

    private void stand(Player player, int x, int z) {
        check(player.teleport(new Location(world, x + .5, 202, z + .5)), "teleport " + player.getName());
    }

    private void returnToSpawn() {
        check(builder.teleport(world.getSpawnLocation()), "builder returned to spawn");
        check(miner.teleport(world.getSpawnLocation()), "miner returned to spawn");
    }

    private void modes(GameMode builderMode, GameMode minerMode) {
        builder.setGameMode(builderMode);
        miner.setGameMode(minerMode);
    }

    private NamespacedKey markKey(Block block) {
        return new NamespacedKey("sharecontrol",
            "block_mark_" + block.getX() + "_" + block.getY() + "_" + block.getZ());
    }

    private byte[] mark(Block block) {
        return block.getChunk().getPersistentDataContainer().get(markKey(block), PersistentDataType.BYTE_ARRAY);
    }

    private UUID builderId(Block block) {
        byte[] bytes = mark(block);
        if (bytes == null || bytes.length < 26) return null;
        ByteBuffer data = ByteBuffer.wrap(bytes);
        if (data.getInt() != 0x5343424d) return null;
        int version = data.getInt();
        if (version != 1 && version != 2) return null;
        int size = Short.toUnsignedInt(data.getShort());
        if (bytes.length != 10 + size + (version == 1 ? 16 : 32)) return null;
        byte[] material = new byte[size];
        data.get(material);
        if (!new String(material, StandardCharsets.UTF_8).equals(block.getType().getKey().getKey())) return null;
        return new UUID(data.getLong(), data.getLong());
    }

    private byte[] seedRecord(String material, UUID id) {
        byte[] key = material.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(26 + key.length).putInt(0x5343424d).putInt(1)
            .putShort((short) key.length).put(key)
            .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private void seed(Block block) {
        block.getChunk().getPersistentDataContainer().set(markKey(block), PersistentDataType.BYTE_ARRAY,
            seedRecord(block.getType().getKey().getKey(), builder.getUniqueId()));
    }

    // The placement is a public event fixture. Mining below uses Player.breakBlock.
    private void place(Block target, Material material) {
        target.setType(Material.AIR, false);
        var previous = target.getState();
        target.setType(material, false);
        var event = new BlockPlaceEvent(target, previous, target.getRelative(BlockFace.DOWN),
            new ItemStack(material), builder, true, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled() || !event.canBuild()) previous.update(true, false);
        if (target.equals(cancelledPlace)) check(event.isCancelled(), "external placement cancelled");
        else check(!event.isCancelled() && target.getType() == material, "placement event accepted " + target.getX());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void cancelPlacement(BlockPlaceEvent event) {
        if (event.getBlock().equals(cancelledPlace)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void cancelMining(BlockBreakEvent event) {
        if (event.getBlock().equals(cancelledBreak)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeMining(BlockBreakEvent event) {
        if (event.getBlock().equals(miningControl)) {
            controlEventXp = event.getExpToDrop();
            getLogger().info("BLOCK CONTROL event cancelled=" + event.isCancelled()
                + " dropItems=" + event.isDropItems() + " expToDrop=" + controlEventXp
                + " tool=" + event.getPlayer().getInventory().getItemInMainHand());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void observeItem(ItemSpawnEvent event) {
        if (miningControl != null && event.getLocation().getWorld() == world
            && event.getLocation().distanceSquared(miningControl.getLocation()) < 64
            && event.getEntity().getItemStack().getType() == Material.DIAMOND)
            spawnedDiamonds += event.getEntity().getItemStack().getAmount();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void observeExperience(EntitySpawnEvent event) {
        if (miningControl != null && event.getEntity() instanceof ExperienceOrb orb && event.getLocation().getWorld() == world
            && event.getLocation().distanceSquared(miningControl.getLocation()) < 64)
            spawnedXp += orb.getExperience();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observeUnload(ChunkUnloadEvent event) {
        if (event.getWorld() != world) return;
        int x = event.getChunk().getX();
        int z = event.getChunk().getZ();
        if (x == 256 && z == 256) {
            markedChunkUnloaded = true;
            getLogger().info("BLOCK UNLOAD marked chunk save=" + event.isSaveChunk());
        }
        if (z == 32 && x == 32) unload32++;
        if (z == 32 && x == 33) unload33++;
        if (z == 32 && x == 35) unload35++;
    }

    private int diamonds(Player player) {
        return player.getInventory().all(Material.DIAMOND).values().stream().mapToInt(ItemStack::getAmount).sum();
    }

    private void beginControl(Block target) {
        miningControl = target;
        controlDiamonds = diamonds(miner);
        builderDiamonds = diamonds(builder);
        controlXp = miner.calculateTotalExperiencePoints();
        builderControlXp = builder.calculateTotalExperiencePoints();
        spawnedDiamonds = 0;
        spawnedXp = 0;
        controlEventXp = -1;
        getLogger().info("BLOCK CONTROL before tool=" + miner.getInventory().getItemInMainHand()
            + " inventory_diamonds=" + controlDiamonds + " player_xp=" + controlXp
            + " builder_xp=" + builderControlXp + " world_diamonds=" + itemCount(target, Material.DIAMOND)
            + " world_xp=" + controlWorldXp(target));
        check(controlWorldXp(target) == 0, "mining control starts without nearby experience");
    }

    private void verifyControl(Block target, String phase) {
        int worldDiamonds = itemCount(target, Material.DIAMOND);
        int worldXp = controlWorldXp(target);
        int inventoryDelta = diamonds(miner) - controlDiamonds;
        int xpDelta = miner.calculateTotalExperiencePoints() - controlXp;
        int builderDelta = builder.calculateTotalExperiencePoints() - builderControlXp;
        getLogger().info("BLOCK CONTROL " + phase + " after tool=" + miner.getInventory().getItemInMainHand()
            + " world_diamonds=" + worldDiamonds + " inventory_delta=" + inventoryDelta
            + " world_xp=" + worldXp + " miner_xp_delta=" + xpDelta + " builder_xp_delta=" + builderDelta
            + " spawned_diamonds=" + spawnedDiamonds + " spawned_xp=" + spawnedXp
            + " event_xp=" + controlEventXp);
        check(worldDiamonds + inventoryDelta == 1 && spawnedDiamonds == 1,
            "ordinary ore yields one diamond " + phase);
        // One orb may represent multiple awards. Require collection before comparing balances.
        check(world.getEntitiesByClass(ExperienceOrb.class).isEmpty() && controlEventXp > 0 &&
            xpDelta + builderDelta == controlEventXp,
            "ordinary ore experience balances in world and both players " + phase);
        miningControl = null;
    }

    private int controlWorldXp(Block block) {
        return world.getNearbyEntities(block.getLocation().add(.5,.5,.5), 16, 16, 16).stream()
            .filter(entity -> entity instanceof ExperienceOrb)
            .mapToInt(entity -> ((ExperienceOrb) entity).getExperience()).sum();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void piston(BlockPistonExtendEvent event) {
        if (event.getBlock().equals(watchedPiston) && !event.isCancelled()) observedPistons++;
        if (event.getBlock().equals(watchedCrossPiston)) crossCancelled = event.isCancelled();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void retract(BlockPistonRetractEvent event) {
        if (event.getBlock().equals(watchedPiston))
            getLogger().info("BLOCK PISTON retract cancelled=" + event.isCancelled() + " blocks=" + event.getBlocks());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void explosion(EntityExplodeEvent event) {
        observeBlast(event.blockList(), event.getEntity() instanceof TNTPrimed ? 0
            : event.getEntity() instanceof Creeper ? 1 : -1);
        if (event.getEntity() instanceof TNTPrimed) event.setYield(1);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void blockExplosion(BlockExplodeEvent event) {
        observeBlast(event.blockList(), 2);
    }

    private void observeBlast(java.util.List<Block> blocks, int source) {
        if (watchedBlastA != null && blocks.contains(watchedBlastA) && blocks.contains(watchedBlastB)) {
            mixedBlast = true;
            observedBlasts++;
            blastSource = source;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void cancelEntityExplosion(EntityExplodeEvent event) {
        if (cancelBlast && watchedBlastB != null && event.blockList().contains(watchedBlastB))
            event.setCancelled(true);
    }

    private void preparePlacement() {
        protectPhase = true;
        world.setChunkForceLoaded(256, 256, true);
        modes(GameMode.CREATIVE, GameMode.SURVIVAL);
        stand(builder, 4104, 4104);
        stand(miner, 4104, 4104);
        later(20, () -> {
            for (int x = 4096; x <= 4114; x++) for (int z = 4096; z <= 4116; z++)
                world.getBlockAt(x, 199, z).setType(Material.STONE, false);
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
            later(10, this::protectMining);
        });
    }

    private void protectMining() {
        for (int x = 5; x <= 7; x++) check(builder.getUniqueId().equals(builderId(ore(x))),
            "placement records builder " + x);
        check(mark(ore(8)) == null && ore(8).getType().isAir(), "cancelled placement leaves no mark");
        miner.addAttachment(this, "sharecontrol.bypass.protected-break", false);
        miner.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
        world.getBlockAt(4108,199,4110).setType(Material.STONE, false);
        stand(miner, 4108, 4110);
        check(builder.teleport(world.getSpawnLocation()), "builder moved away from mining control");
        check(!miner.breakBlock(ore(4)) && ore(4).getType() == Material.STONE &&
            builder.getUniqueId().equals(builderId(ore(4))), "protected stone and builder retained");
        check(mark(ore(3)) == null && ore(3).getType() == Material.STONE, "ordinary stone has no mark");
        check(!miner.breakBlock(ore(5)), "other Survival player denied protected ore");
        check(ore(5).getType() == Material.DIAMOND_ORE && builderId(ore(5)) != null,
            "protected ore and mark retained");
        cancelledBreak = ore(10);
        check(!miner.breakBlock(cancelledBreak), "external cancellation denied ordinary ore");
        check(cancelledBreak.getType() == Material.DIAMOND_ORE && mark(cancelledBreak) == null,
            "cancelled ordinary ore remains unmarked");
        cancelledBreak = null;
        beginControl(ore(9));
        check(miner.breakBlock(ore(9)), "ordinary ore broken by Survival");
        check(miner.teleport(ore(9).getLocation().add(.5, .1, .5)), "miner collects protect control");
        later(60, () -> {
            check(ore(9).getType().isAir(), "ordinary ore removed");
            verifyControl(ore(9), "protect");
            originalMark = mark(ore(5));
            check(originalMark != null, "marked record captured before unload");
            world.setChunkForceLoaded(256, 256, false);
            returnToSpawn();
            later(100, () -> unloadMarked(0));
        });
    }

    private void unloadMarked(int attempt) {
        check(!world.isChunkForceLoaded(256, 256), "marked chunk force ticket released");
        if (world.isChunkLoaded(256, 256)) {
            boolean requested = world.unloadChunkRequest(256, 256);
            getLogger().info("BLOCK UNLOAD marked request=" + requested + " attempt=" + attempt
                + " tickets=" + world.getPluginChunkTickets(256, 256).size());
            if (attempt >= 10) throw new AssertionError("marked chunk remained loaded");
            later(20, () -> unloadMarked(attempt + 1));
            return;
        }
        check(markedChunkUnloaded, "marked chunk emitted unload event");
        check(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "minecraft:save-all flush"),
            "world save and flush accepted");
        if (!markedReadback) {
            markedReadback = true;
            markedChunkUnloaded = false;
            world.getChunkAt(256, 256);
            check(builder.getUniqueId().equals(builderId(ore(4))), "stone builder read back after unload");
            check(Arrays.equals(originalMark, mark(ore(5))), "marked record read back after unload");
            later(40, () -> unloadMarked(0));
            return;
        }
        pistonTests();
    }

    private int itemCount(Block block, Material type) {
        return world.getNearbyEntities(block.getLocation().add(.5,.5,.5), 3, 3, 3).stream()
            .filter(entity -> entity instanceof Item)
            .map(entity -> ((Item) entity).getItemStack()).filter(item -> item.getType() == type)
            .mapToInt(ItemStack::getAmount).sum();
    }

    private int xpCount(Block block) {
        return world.getNearbyEntities(block.getLocation().add(.5,.5,.5), 3, 3, 3).stream()
            .filter(entity -> entity instanceof ExperienceOrb)
            .mapToInt(entity -> ((ExperienceOrb) entity).getExperience()).sum();
    }

    private void prepareMining() {
        modes(GameMode.SURVIVAL, GameMode.SURVIVAL);
        stand(builder, 30, 30);
        stand(miner, 30, 30);
        later(20, () -> {
            check(builder.getUniqueId().equals(builderId(ore(4))), "stone builder survives saved restart");
            check(builder.getUniqueId().equals(builderId(ore(5))), "builder mark survives saved restart");
            miner.addAttachment(this, "sharecontrol.bypass.protected-break", false);
            miner.addAttachment(this, "sharecontrol.command.inspect", true);
            miner.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
            Location eye = new Location(world, 4101.5, 199, 4101);
            eye.setDirection(ore(5).getLocation().add(.5,.5,.5).toVector()
                .subtract(eye.clone().add(0, miner.getEyeHeight(), 0).toVector()));
            check(miner.teleport(eye), "miner aimed at persisted mark");
            check(miner.performCommand("sc inspect"), "real player dispatched inspect");
            // Paper accepts a real command sender. Capture the reply on a separate
            // invocation with the same target and a read-only view of its stored mark.
            try {
                InspectProbe.check(this, miner, builder.getUniqueId(), ore(5));
            } catch (Exception failure) {
                throw new AssertionError("inspect response", failure);
            }
            stand(miner, 4108, 4110);
            beginControl(ore(5));
            check(world.getEntitiesByClass(Item.class).isEmpty(), "dismantle starts with no ground items");
            check(miner.breakBlock(ore(5)), "dismantle accepts marked ore");
            cancelledBreak = ore(6);
            check(!miner.breakBlock(cancelledBreak), "external cancellation denies marked ore");
            cancelledBreak = null;
            later(10, () -> {
                check(ore(5).getType().isAir() && mark(ore(5)) == null,
                    "dismantled ore and mark removed");
                int minerDelta = diamonds(miner) - controlDiamonds;
                int builderDelta = diamonds(builder) - builderDiamonds;
                int minerXpDelta = miner.calculateTotalExperiencePoints() - controlXp;
                int builderXpDelta = builder.calculateTotalExperiencePoints() - builderControlXp;
                int worldItems = world.getEntitiesByClass(Item.class).size();
                int worldXp = world.getEntitiesByClass(ExperienceOrb.class).stream()
                    .mapToInt(ExperienceOrb::getExperience).sum();
                getLogger().info("BLOCK ZERO world_items=" + worldItems + " world_xp=" + worldXp +
                    " diamonds=" + minerDelta + "/" + builderDelta + " xp=" + minerXpDelta + "/" + builderXpDelta +
                    " spawned_diamonds=" + spawnedDiamonds + " spawned_xp=" + spawnedXp + " event_xp=" + controlEventXp);
                check(worldItems == 0 && worldXp == 0 && minerDelta == 0 && builderDelta == 0 &&
                    minerXpDelta == 0 && builderXpDelta == 0 && spawnedDiamonds == 0 && spawnedXp == 0 &&
                    controlEventXp == 0, "dismantled ore yields no resources");
                check(ore(6).getType() == Material.DIAMOND_ORE && builderId(ore(6)) != null,
                    "externally cancelled marked ore retains mark");
                mineStone();
            });
        });
    }

    private int cobblestone() {
        int count = world.getEntitiesByClass(Item.class).stream().map(Item::getItemStack)
            .filter(stack -> stack.getType() == Material.COBBLESTONE).mapToInt(ItemStack::getAmount).sum();
        for (Player actor : new Player[] {builder, miner}) {
            count += actor.getInventory().all(Material.COBBLESTONE).values().stream()
                .mapToInt(ItemStack::getAmount).sum();
        }
        return count;
    }

    private void mineStone() {
        int before = cobblestone();
        beginControl(ore(4));
        check(miner.breakBlock(ore(4)), "marked stone dismantled");
        later(10, () -> {
            check(ore(4).getType().isAir() && mark(ore(4)) == null &&
                world.getEntitiesByClass(Item.class).isEmpty() && cobblestone() == before &&
                world.getEntitiesByClass(ExperienceOrb.class).isEmpty() && controlEventXp == 0 && spawnedXp == 0 &&
                miner.calculateTotalExperiencePoints() == controlXp &&
                builder.calculateTotalExperiencePoints() == builderControlXp, "stone dismantled without items or XP");
            check(mark(ore(3)) == null && ore(3).getType() == Material.STONE &&
                miner.getInventory().getItemInMainHand().getType() == Material.IRON_PICKAXE &&
                miner.breakBlock(ore(3)), "ordinary stone mined with the same pickaxe");
            later(10, () -> {
                check(ore(3).getType().isAir() && cobblestone() == before + 1,
                    "ordinary stone yields exactly one cobblestone");
                getLogger().info("BLOCK STONE marked=0 ordinary=1 cobblestone_before=" + before +
                    " cobblestone_after=" + cobblestone());
                beginControl(ore(10));
                check(miner.breakBlock(ore(10)), "ordinary control remains mineable");
                check(miner.teleport(ore(10).getLocation().add(.5, .1, .5)), "miner collects dismantle control");
                later(60, () -> {
                    verifyControl(ore(10), "dismantle");
                    pistonTests();
                });
            });
        });
    }

    private void pistonTests() {
        int mixedZ = protectPhase ? 400 : 80;
        int vetoZ = mixedZ + 16;
        int crossZ = mixedZ + 36;
        forceArea(78, 100, mixedZ - 1, crossZ + 1);
        for (int z : new int[]{mixedZ, vetoZ}) {
            for (int x = 79; x <= 85; x++) {
                world.getBlockAt(x,199,z).setType(Material.STONE,false);
                block(x,z).setType(Material.AIR,false);
            }
            var piston = (Directional) Material.STICKY_PISTON.createBlockData();
            piston.setFacing(BlockFace.EAST);
            block(80,z).setBlockData(piston,false);
            block(81,z).setType(Material.STONE,false);
            seed(block(81,z));
            block(82,z).setType(Material.GLASS,false);
        }
        byte[] original = mark(block(81, mixedZ));
        byte[] vetoMark = mark(block(81, vetoZ));
        var torch = (Directional) Material.WALL_TORCH.createBlockData();
        torch.setFacing(BlockFace.SOUTH);
        block(81,vetoZ+1).setBlockData(torch,false);
        check(torch.isSupported(block(81,vetoZ+1)), "wall torch supported by marked source");
        for (int x=93; x<=99; x++) {
            world.getBlockAt(x,199,crossZ).setType(Material.STONE,false);
            block(x,crossZ).setType(Material.AIR,false);
        }
        var cross = (Directional) Material.STICKY_PISTON.createBlockData();
        cross.setFacing(BlockFace.EAST);
        block(94,crossZ).setBlockData(cross,false);
        block(95,crossZ).setType(Material.STONE,false);
        seed(block(95,crossZ));
        byte[] crossMark = mark(block(95,crossZ));
        watchedPiston = block(80,mixedZ);
        watchedCrossPiston = block(94,crossZ);
        world.getBlockAt(80,199,mixedZ).setType(Material.REDSTONE_BLOCK,true);
        world.getBlockAt(80,199,vetoZ).setType(Material.REDSTONE_BLOCK,true);
        world.getBlockAt(94,199,crossZ).setType(Material.REDSTONE_BLOCK,true);
        later(20, () -> {
            describeLane("push", 80, 84, mixedZ);
            describeLane("wall", 80, 84, vetoZ);
            describeLane("cross", 94, 97, crossZ);
            check(observedPistons > 0 && block(82,mixedZ).getType() == Material.STONE &&
                block(83,mixedZ).getType() == Material.GLASS && Arrays.equals(original, mark(block(82,mixedZ))) &&
                mark(block(81,mixedZ)) == null, "native mixed push moves mark and ordinary block");
            check(block(81,vetoZ).getType() == Material.STONE && Arrays.equals(vetoMark, mark(block(81,vetoZ))) &&
                block(81,vetoZ+1).getType() == Material.WALL_TORCH,
                "direct wall torch veto preserves entire marked push");
            check(crossCancelled && block(95,crossZ).getType() == Material.STONE
                && Arrays.equals(crossMark, mark(block(95,crossZ)))
                && block(96,crossZ).getType().isAir() && mark(block(96,crossZ)) == null,
                "cross-chunk push veto preserves source and destination");
            world.getBlockAt(80,199,mixedZ).setType(Material.STONE,true);
            world.getBlockAt(80,199,vetoZ).setType(Material.STONE,true);
            world.getBlockAt(94,199,crossZ).setType(Material.STONE,true);
            later(20, () -> {
                describeLane("pull", 80, 84, mixedZ);
                check(block(81,mixedZ).getType() == Material.STONE && Arrays.equals(original, mark(block(81,mixedZ))) &&
                    block(82,mixedZ).getType().isAir() && mark(block(82,mixedZ)) == null &&
                    block(83,mixedZ).getType() == Material.GLASS && mark(block(83,mixedZ)) == null,
                    "native sticky pull returns mark");
                blastTest(0);
            });
        });
    }

    private void forceArea(int minX, int maxX, int minZ, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
            long key = ((long) cx << 32) | (cz & 0xffffffffL);
            if (!world.isChunkForceLoaded(cx, cz)) {
                world.setChunkForceLoaded(cx, cz, true);
                forcedChunks.add(key);
            }
        }
    }

    private void describeLane(String label, int start, int end, int z) {
        for (int x = start; x <= end; x++) {
            Block target = block(x,z);
            byte[] data = mark(target);
            getLogger().info("BLOCK PISTON " + label + " " + x + "/" + z + " " + target.getType()
                + " mark=" + (data == null ? "none" : HexFormat.of().formatHex(data)));
        }
    }

    private void blastTest(int index) {
        if (index == 4) {
            rewardBlast();
            return;
        }
        int x = 160 + index * 32;
        int z = protectPhase ? 448 : 160;
        forceArea(x-5, x+5, z-5, z+5);
        Block protectedBlock = block(x-1,z);
        Block ordinary = block(x+1,z);
        protectedBlock.setType(Material.GLASS,false);
        seed(protectedBlock);
        ordinary.setType(Material.GLASS,false);
        watchedBlastA = protectedBlock;
        watchedBlastB = ordinary;
        observedBlasts = 0;
        mixedBlast = false;
        cancelBlast = index == 3;
        blastSource = -1;
        Location center = new Location(world,x+.5,200.5,z+.5);
        switch (index) {
            case 0 -> world.spawn(center,TNTPrimed.class,t -> {
                t.setGravity(false); t.setFuseTicks(1); t.setYield(4);
            });
            case 1 -> world.spawn(center,Creeper.class,c -> {
                c.setGravity(false); c.setAI(false); c.setExplosionRadius(4);
            }).explode();
            case 2 -> world.createExplosion(center,4,false,true);
            case 3 -> world.spawn(center,TNTPrimed.class,t -> {
                t.setGravity(false); t.setFuseTicks(1); t.setYield(4);
            });
            default -> throw new AssertionError();
        }
        later(10, () -> {
            check(observedBlasts > 0 && mixedBlast && blastSource == (index == 3 ? 0 : index),
                "native mixed explosion observed " + index);
            check(protectedBlock.getType() == Material.GLASS && builderId(protectedBlock) != null,
                "explosion retains marked glass " + index);
            check(ordinary.getType() == (cancelBlast ? Material.GLASS : Material.AIR) && mark(ordinary) == null,
                "explosion removes ordinary glass " + index);
            cancelBlast = false;
            watchedBlastA = null;
            watchedBlastB = null;
            blastTest(index + 1);
        });
    }

    private void rewardBlast() {
        int z = protectPhase ? 448 : 160;
        forceArea(250, 262, z-6, z+6);
        Block protectedBlock = block(255, z);
        Block ordinary = block(257, z);
        protectedBlock.setType(Material.OAK_PLANKS, false);
        seed(protectedBlock);
        ordinary.setType(Material.DIRT, false);
        watchedBlastA = protectedBlock;
        watchedBlastB = ordinary;
        mixedBlast = false;
        Location center = new Location(world,256.5,200.5,z+.5);
        world.spawn(center,TNTPrimed.class,t -> {
            t.setGravity(false); t.setFuseTicks(1); t.setYield(4);
        });
        later(10, () -> {
            check(mixedBlast && protectedBlock.getType() == Material.OAK_PLANKS
                && builderId(protectedBlock) != null && ordinary.getType().isAir(),
                "TNT reward control preserves marked block and removes ordinary");
            check(itemCount(ordinary, Material.DIRT) == 1 && itemCount(ordinary, Material.OAK_PLANKS) == 0
                && xpCount(ordinary) == 0, "TNT yields ordinary dirt and no marked rewards");
            watchedBlastA = null;
            watchedBlastB = null;
            if (!protectPhase) seedPerformanceWorld();
            later(10, () -> finish(protectPhase ? "protect" : "dismantle"));
        });
    }

    private void seedPerformanceWorld() {
        for (int x = 512; x < 544; x++) for (int z = 512; z < 528; z++) {
            Block target = block(x,z);
            target.setType(Material.STONE,false);
            if (x >= 528) seed(target);
        }
        // Generate and save the empty comparison chunk before the measured restart.
        world.getChunkAt(34,32);
        for (int x = 560; x < 576; x++) for (int z = 512; z < 528; z++) {
            Block target = block(x,z);
            target.setType(Material.STONE, false);
            seed(target);
        }
    }

    private void preparePerformance(String phase) {
        check(Bukkit.getPluginManager().isPluginEnabled("ShareControl") == phase.equals("performance"),
            "expected ShareControl state " + phase);
        modes(GameMode.CREATIVE, GameMode.SURVIVAL);
        later(20, () -> {
            check(!world.isChunkLoaded(34,32) && !world.isChunkLoaded(32,32) && !world.isChunkLoaded(33,32)
                && !world.isChunkLoaded(35,32),
                "comparison chunks start cold " + phase);
            long start = System.nanoTime();
            world.getChunkAt(34,32);
            long emptyNanos = System.nanoTime() - start;
            int emptyBytes = chunkPdcBytes(34);
            check(chunkMarkCount(34) == 0, "cold empty chunk has no marks " + phase);
            start = System.nanoTime();
            world.getChunkAt(32,32);
            long ordinaryLoad = System.nanoTime() - start;
            start = System.nanoTime();
            world.getChunkAt(33,32);
            long denseLoad = System.nanoTime() - start;
            boolean stableAlreadyLoaded = world.isChunkLoaded(35,32);
            start = System.nanoTime();
            world.getChunkAt(35,32);
            long stableLoad = System.nanoTime() - start;
            stableDenseMarks = readChunkMarks(35);
            stableDenseBytes = chunkPdcBytes(35);
            check(stableDenseMarks.size() == 256, "unchanged dense chunk has 256 marks " + phase);
            check(chunkMarkCount(32) == 0 && chunkMarkCount(33) == 256, "initial chunk mark counts " + phase);
            getLogger().info("BLOCK METRIC " + phase + " cold_empty_ns=" + emptyNanos
                + " cold_ordinary_load_ns=" + ordinaryLoad + " cold_dense_load_ns=" + denseLoad
                + " stable_dense_load_ns=" + stableLoad + " stable_already_loaded=" + stableAlreadyLoaded
                + " stable_dense_pdc_bytes=" + stableDenseBytes
                + " empty_pdc_bytes=" + emptyBytes + " ordinary_pdc_bytes=" + chunkPdcBytes(32)
                + " dense_pdc_bytes=" + chunkPdcBytes(33));
            forceArea(512,543,512,527);
            performanceBatch(phase, 0);
        });
    }

    private int chunkPdcBytes(int cx) {
        try {
            return world.getChunkAt(cx,32).getPersistentDataContainer().serializeToBytes().length;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private long chunkMarkCount(int cx) {
        return world.getChunkAt(cx,32).getPersistentDataContainer().getKeys().stream()
            .filter(key -> key.getNamespace().equals("sharecontrol") && key.getKey().startsWith("block_mark_"))
            .count();
    }

    private Map<String, String> readChunkMarks(int cx) {
        var data = world.getChunkAt(cx,32).getPersistentDataContainer();
        Map<String, String> marks = new TreeMap<>();
        for (var key : data.getKeys()) {
            if (key.getNamespace().equals("sharecontrol") && key.getKey().startsWith("block_mark_")) {
                byte[] bytes = data.get(key, PersistentDataType.BYTE_ARRAY);
                if (bytes == null) throw new AssertionError("Unreadable mark " + key);
                marks.put(key.toString(), HexFormat.of().formatHex(bytes));
            }
        }
        return marks;
    }

    private void performanceBatch(String phase, int batch) {
        miner.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
        builder.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE));
        long start = System.nanoTime();
        int ordinary = 0;
        for (int x=512+4*batch; x<516+4*batch; x++) for (int z=512; z<528; z++)
            if (miner.breakBlock(block(x,z))) ordinary++;
        long ordinaryNanos = System.nanoTime() - start;
        start = System.nanoTime();
        int dense = 0;
        for (int x=528+4*batch; x<532+4*batch; x++) for (int z=512; z<528; z++)
            if (builder.breakBlock(block(x,z))) dense++;
        long denseNanos = System.nanoTime() - start;
        check(ordinary == 64 && dense == 64, "ordinary and dense workload " + phase + "/" + batch);
        later(5, () -> {
            boolean candidate = Bukkit.getPluginManager().isPluginEnabled("ShareControl");
            long expectedMarks = candidate ? 256 - 64 * (batch + 1) : 256;
            check(chunkMarkCount(33) == expectedMarks, "settled dense marks " + phase + "/" + batch);
            check(chunkMarkCount(32) == 0, "ordinary chunk remains unmarked " + phase + "/" + batch);
            benchmarkOrdinaryBytes = chunkPdcBytes(32);
            benchmarkDenseBytes = chunkPdcBytes(33);
            benchmarkMarks = expectedMarks;
            getLogger().info("BLOCK METRIC " + phase + " batch=" + batch + " ordinary_64_ns=" + ordinaryNanos
                + " dense_64_ns=" + denseNanos + " ordinary_pdc_bytes=" + benchmarkOrdinaryBytes
                + " dense_pdc_bytes=" + benchmarkDenseBytes + " dense_marks=" + expectedMarks
                + " average_tick_ms=" + Bukkit.getAverageTickTime());
            world.getNearbyEntities(new Location(world,528,200,520), 24, 8, 16).stream()
                .filter(entity -> entity instanceof Item || entity instanceof ExperienceOrb)
                .forEach(entity -> entity.remove());
            if (batch < 3) {
                later(5, () -> performanceBatch(phase, batch + 1));
            } else {
                releaseForcedChunks();
                returnToSpawn();
                later(100, () -> unloadPerformance(phase, 0));
            }
        });
    }

    private void unloadPerformance(String phase, int cycle) {
        int before32 = unload32;
        int before33 = unload33;
        int before35 = unload35;
        world.getChunkAt(32,32);
        world.getChunkAt(33,32);
        world.getChunkAt(35,32);
        later(40, () -> confirmPerformanceUnload(phase, cycle, before32, before33, before35, 0));
    }

    private void confirmPerformanceUnload(String phase, int cycle, int before32, int before33, int before35, int attempt) {
        boolean done = !world.isChunkLoaded(32,32) && !world.isChunkLoaded(33,32) && !world.isChunkLoaded(35,32)
            && unload32 > before32 && unload33 > before33 && unload35 > before35;
        if (!done) {
            if (world.isChunkLoaded(32,32)) world.unloadChunkRequest(32,32);
            if (world.isChunkLoaded(33,32)) world.unloadChunkRequest(33,32);
            if (world.isChunkLoaded(35,32)) world.unloadChunkRequest(35,32);
            if (attempt >= 10) throw new AssertionError("performance chunks did not unload " + phase + "/" + cycle);
            later(20, () -> confirmPerformanceUnload(phase, cycle, before32, before33, before35, attempt + 1));
            return;
        }
        check(true, "performance chunks unloaded " + phase + " " + cycle);
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long maxTick = Arrays.stream(Bukkit.getTickTimes()).max().orElse(0);
        getLogger().info("BLOCK METRIC " + phase + " unload_cycle=" + cycle + " heap_used=" + heap.getUsed()
            + " average_tick_ms=" + Bukkit.getAverageTickTime() + " max_sample_tick_ns=" + maxTick);
        long ordinaryMarks = chunkMarkCount(32);
        long denseMarks = chunkMarkCount(33);
        check(ordinaryMarks == 0 && denseMarks == benchmarkMarks,
            "saved marks after unload and reload " + phase + "/" + cycle);
        int ordinaryBytes = chunkPdcBytes(32);
        int denseBytes = chunkPdcBytes(33);
        int stableBytes = chunkPdcBytes(35);
        check(stableDenseMarks.equals(readChunkMarks(35)) && stableBytes == stableDenseBytes,
            "unchanged dense marks and PDC size survive reload " + phase + "/" + cycle);
        getLogger().info("BLOCK METRIC " + phase + " reload_cycle=" + cycle
            + " ordinary_pdc_bytes=" + ordinaryBytes + " dense_pdc_bytes=" + denseBytes
            + " stable_dense_pdc_bytes=" + stableBytes + " stable_dense_marks=" + stableDenseMarks.size()
            + " dense_marks=" + denseMarks + " before_unload_bytes="
            + benchmarkOrdinaryBytes + "/" + benchmarkDenseBytes);
        if (cycle < 2) {
            unloadPerformance(phase, cycle + 1);
            return;
        }
        finish(phase);
    }

    private void releaseForcedChunks() {
        for (long key : forcedChunks) world.setChunkForceLoaded((int) (key >> 32), (int) key, false);
        forcedChunks.clear();
    }

    private void finish(String phase) {
        releaseForcedChunks();
        getLogger().info("BLOCK COMPLETE " + phase + " checks=" + checks);
        Bukkit.shutdown();
    }
}
