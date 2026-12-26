// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

public final class NaturalProbe extends JavaPlugin {
    private final String phase = System.getProperty("natural.phase");
    private final Path record = Path.of("terrain.txt");
    private World world;
    private Player builder, miner;
    private Block ore, stone, placedOre, placedStone;

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        later(10, () -> ready(0));
    }

    private void ready(int attempt) {
        builder = Bukkit.getPlayerExact("PlanEight");
        miner = Bukkit.getPlayerExact("ObserverNine");
        need(attempt < 100, "missing actor");
        if (builder == null || miner == null) {
            later(10, () -> ready(attempt + 1));
            return;
        }
        builder.setInvulnerable(true);
        miner.setInvulnerable(true);
        miner.addAttachment(this, "sharecontrol.bypass.protected-break", false);
        need(miner.getGameMode() == GameMode.SURVIVAL, "Survival miner");
        miner.getInventory().setItemInMainHand(ItemStack.of(Material.IRON_PICKAXE));
        if (phase.equals("prepare")) {
            builder.setGameMode(GameMode.CREATIVE);
            later(10, () -> scan(0));
        } else {
            later(10, this::restore);
        }
    }

    private void scan(int index) {
        need(index < 100, "no suitable generated deposit");
        var spawn = world.getSpawnLocation();
        var chunk = world.getChunkAt((spawn.getBlockX() >> 4) + index % 10, (spawn.getBlockZ() >> 4) + index / 10);
        var snapshot = chunk.getChunkSnapshot();
        for (int y = 1; y <= 16; y++) for (int x = 2; x < 13; x++) for (int z = 2; z < 13; z++) {
            if (snapshot.getBlockType(x, y, z) != Material.DIAMOND_ORE ||
                snapshot.getBlockType(x + 1, y, z) != Material.STONE) continue;
            locate(chunk.getBlock(x, y, z));
            getLogger().info("NATURAL INPUT generated " + ore.getLocation() + " stone=" + stone.getType());
            prepare();
            return;
        }
        later(1, () -> scan(index + 1));
    }

    private void locate(Block target) {
        ore = target;
        stone = ore.getRelative(1, 0, 0);
        placedOre = ore.getRelative(0, 0, 1);
        placedStone = ore.getRelative(1, 0, 1);
        natural();
    }

    private void natural() {
        need(ore.getType() == Material.DIAMOND_ORE && stone.getType() == Material.STONE &&
            mark(ore) == null && mark(stone) == null, "untouched terrain controls");
    }

    private void prepare() {
        need(builder.getGameMode() == GameMode.CREATIVE, "Creative builder");
        // Prepare the room around the two generated blocks without replacing either of them.
        for (int x = -1; x <= 2; x++) for (int z = -1; z <= 2; z++) for (int y = -1; y <= 3; y++) {
            if (y == 0 && z == 0 && (x == 0 || x == 1)) continue;
            ore.getRelative(x, y, z).setType(y < 0 ? Material.BEDROCK : Material.AIR, false);
        }
        stand(miner, ore.getRelative(-1, 0, 0));
        stand(builder, ore.getRelative(2, 0, 1));
        place(builder, placedOre, Material.DIAMOND_ORE);
        place(builder, placedStone, Material.STONE);
        Block replacement = ore.getRelative(-1, 0, 1);
        place(builder, replacement, Material.STONE);
        later(10, () -> {
            need(mark(placedOre) != null && mark(placedStone) != null && mark(replacement) != null, "three marks");
            byte[] saved = mark(placedStone);
            need(!miner.breakBlock(placedOre) && !miner.breakBlock(placedStone), "both protected");
            need(placedOre.getType() == Material.DIAMOND_ORE && placedStone.getType() == Material.STONE &&
                Arrays.equals(saved, mark(placedStone)), "protected marks retained");
            replacement.setType(Material.AIR, false);
            need(mark(replacement) != null, "stale mark present before replacement");
            place(miner, replacement, Material.COBBLESTONE);
            World other = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NETHER)
                .findFirst().orElseThrow();
            var twin = other.getBlockAt(placedStone.getX(), placedStone.getY(), placedStone.getZ());
            twin.setType(Material.STONE, false);
            need(mark(twin) == null && Arrays.equals(saved, mark(placedStone)), "independent identical coordinates");
            later(10, () -> {
                need(mark(replacement) == null && replacement.getType() == Material.COBBLESTONE, "stale mark cleared");
                getLogger().info("NATURAL INPUT stale mark cleared, independent twin " + twin.getLocation());
                natural();
                try {
                    Files.write(record, List.of(ore.getX() + " " + ore.getY() + " " + ore.getZ(),
                        HexFormat.of().formatHex(mark(placedOre)), HexFormat.of().formatHex(mark(placedStone))));
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                finish();
            });
        });
    }

    private void restore() {
        try {
            var lines = Files.readAllLines(record);
            var pos = Arrays.stream(lines.getFirst().split(" ")).mapToInt(Integer::parseInt).toArray();
            locate(world.getBlockAt(pos[0], pos[1], pos[2]));
            need(Arrays.equals(mark(placedOre), HexFormat.of().parseHex(lines.get(1))) &&
                Arrays.equals(mark(placedStone), HexFormat.of().parseHex(lines.get(2))), "marks match saved bytes");
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
        int xp = miner.calculateTotalExperiencePoints();
        int other = builder.calculateTotalExperiencePoints();
        need(items(Material.DIAMOND) == 0 && items(Material.COBBLESTONE) == 0, "clean balances");
        need(miner.breakBlock(placedOre) && miner.breakBlock(placedStone), "dismantle");
        later(12, () -> {
            need(placedOre.getType().isAir() && placedStone.getType().isAir() &&
                mark(placedOre) == null && mark(placedStone) == null, "dismantled both");
            need(items(Material.DIAMOND) == 0 && items(Material.COBBLESTONE) == 0 &&
                world.getEntitiesByClass(ExperienceOrb.class).isEmpty() && xp == miner.calculateTotalExperiencePoints() &&
                other == builder.calculateTotalExperiencePoints(), "no dismantle rewards");
            natural();
            need(miner.breakBlock(stone) && miner.breakBlock(ore), "mined terrain");
            stand(miner, ore);
            later(65, () -> {
                int gain = miner.calculateTotalExperiencePoints() - xp;
                need(items(Material.DIAMOND) == 1 && items(Material.COBBLESTONE) == 1 && gain > 0 &&
                    world.getEntitiesByClass(ExperienceOrb.class).isEmpty() &&
                    builder.calculateTotalExperiencePoints() == other, "terrain mining rewards");
                getLogger().info("NATURAL INPUT marked=0 ordinary=1 diamond, 1 cobblestone, miner xp=" + gain);
                finish();
            });
        });
    }

    private int items(Material type) {
        int count = world.getEntitiesByClass(Item.class).stream().map(Item::getItemStack)
            .filter(s -> s.getType() == type).mapToInt(ItemStack::getAmount).sum();
        for (var player : List.of(builder, miner))
            count += player.getInventory().all(type).values().stream().mapToInt(ItemStack::getAmount).sum();
        return count;
    }

    private void place(Player player, Block block, Material type) {
        var before = block.getState();
        block.setType(type, false);
        var event = new BlockPlaceEvent(block, before, block.getRelative(BlockFace.DOWN),
            ItemStack.of(type), player, true, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(event);
        need(!event.isCancelled() && event.canBuild(), "placement " + type);
    }

    private byte[] mark(Block block) {
        var key = new NamespacedKey("sharecontrol",
            "block_mark_" + block.getX() + "_" + block.getY() + "_" + block.getZ());
        return block.getChunk().getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
    }

    private void stand(Player actor, Block block) {
        need(actor.teleport(block.getLocation().add(.5, .1, .5)), "teleport");
    }

    private void later(int ticks, Runnable task) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                task.run();
            } catch (Throwable failure) {
                getLogger().log(java.util.logging.Level.SEVERE, "NATURAL FAIL " + phase, failure);
                Bukkit.shutdown();
            }
        }, ticks);
    }

    private void finish() {
        getLogger().info("NATURAL PASS " + phase);
        Bukkit.shutdown();
    }

    private static void need(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
