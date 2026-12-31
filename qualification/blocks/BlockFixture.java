// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

final class BlockFixture {
    final JavaPlugin plugin;
    final World world;
    final Player builder;
    final Player miner;
    private int checks;
    private final Set<Long> forcedChunks = new LinkedHashSet<>();

    BlockFixture(JavaPlugin plugin, World world, Player builder, Player miner) {
        this.plugin = plugin;
        this.world = world;
        this.builder = builder;
        this.miner = miner;
    }

    void later(int ticks, Runnable action) {
        later(plugin, ticks, action);
    }

    static void later(JavaPlugin plugin, int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try {
                action.run();
            } catch (Throwable failure) {
                plugin.getLogger().log(Level.SEVERE, "BLOCK QUALIFICATION FAIL", failure);
                Bukkit.shutdown();
            }
        }, ticks);
    }

    void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }

        checks++;
        plugin.getLogger().info("BLOCK PASS " + description);
    }

    Block block(int x, int z) {
        return world.getBlockAt(x, 200, z);
    }

    void returnToSpawn() {
        check(builder.teleport(world.getSpawnLocation()), "builder returned to spawn");
        check(miner.teleport(world.getSpawnLocation()), "miner returned to spawn");
    }

    void modes(GameMode builderMode, GameMode minerMode) {
        builder.setGameMode(builderMode);
        miner.setGameMode(minerMode);
    }

    private NamespacedKey markKey(Block block) {
        return new NamespacedKey("sharecontrol",
            "block_mark_" + block.getX() + "_" + block.getY() + "_" + block.getZ());
    }

    byte[] mark(Block block) {
        return block.getChunk().getPersistentDataContainer().get(markKey(block), PersistentDataType.BYTE_ARRAY);
    }

    UUID builderId(Block block) {
        byte[] bytes = mark(block);
        if (bytes == null || bytes.length < 26) {
            return null;
        }

        ByteBuffer data = ByteBuffer.wrap(bytes);
        if (data.getInt() != 0x5343424d) {
            return null;
        }

        int version = data.getInt();
        if (version != 1 && version != 2) {
            return null;
        }

        int size = Short.toUnsignedInt(data.getShort());
        if (bytes.length != 10 + size + (version == 1 ? 16 : 32)) {
            return null;
        }

        byte[] material = new byte[size];
        data.get(material);
        if (!new String(material, StandardCharsets.UTF_8).equals(block.getType().getKey().getKey())) {
            return null;
        }

        return new UUID(data.getLong(), data.getLong());
    }

    private byte[] seedRecord(String material, UUID id) {
        byte[] key = material.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(26 + key.length).putInt(0x5343424d).putInt(1)
            .putShort((short) key.length).put(key)
            .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    void seed(Block block) {
        block.getChunk().getPersistentDataContainer().set(markKey(block), PersistentDataType.BYTE_ARRAY,
            seedRecord(block.getType().getKey().getKey(), builder.getUniqueId()));
    }

    int itemCount(Block block, Material type) {
        return world.getNearbyEntities(block.getLocation().add(.5, .5, .5), 3, 3, 3).stream()
            .filter(entity -> entity instanceof Item)
            .map(entity -> ((Item) entity).getItemStack()).filter(item -> item.getType() == type)
            .mapToInt(ItemStack::getAmount).sum();
    }

    int xpCount(Block block) {
        return world.getNearbyEntities(block.getLocation().add(.5, .5, .5), 3, 3, 3).stream()
            .filter(entity -> entity instanceof ExperienceOrb)
            .mapToInt(entity -> ((ExperienceOrb) entity).getExperience()).sum();
    }

    void forceArea(int minX, int maxX, int minZ, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                long key = ((long) cx << 32) | (cz & 0xffffffffL);
                if (!world.isChunkForceLoaded(cx, cz)) {
                    world.setChunkForceLoaded(cx, cz, true);
                    forcedChunks.add(key);
                }
            }
        }
    }

    void releaseForcedChunks() {
        for (long key : forcedChunks) {
            world.setChunkForceLoaded((int) (key >> 32), (int) key, false);
        }

        forcedChunks.clear();
    }

    void finish(String phase) {
        releaseForcedChunks();
        plugin.getLogger().info("BLOCK COMPLETE " + phase + " checks=" + checks);
        Bukkit.shutdown();
    }
}
