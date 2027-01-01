// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import qualification.BlockMarkFixture;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;

final class MovementFixture implements Listener {
    final JavaPlugin plugin;
    final World world;
    private int checks;
    private PermissionAttachment bypass;

    MovementFixture(JavaPlugin plugin, World world) {
        this.plugin = plugin;
        this.world = world;
    }

    void complete(String phase) {
        plugin.getLogger().info("PROBE COMPLETE " + phase + " " + checks);
    }

    void setBypass(boolean allowed) {
        bypass.setPermission("sharecontrol.bypass.protected-break", allowed);
    }

    void verifyDisposable() {
        try {
            Path root = Path.of("/work/movement").toRealPath();
            Path cwd = Path.of(".").toRealPath();
            Path marker = cwd.resolve(".disposable-movement-probe");
            Path folder = world.getWorldFolder().toPath().toRealPath();
            Path save = cwd.resolve("world").toRealPath();
            plugin.getLogger().info("Checking disposable world " + folder + " name=" + world.getName()
                + " ip=" + Bukkit.getIp() + " port=" + Bukkit.getPort());
            if (!cwd.startsWith(root) || cwd.getParent() == null || !cwd.getParent().getParent().equals(root)
                || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                || !Files.readString(marker).equals("ShareControl disposable movement probe\n")
                || !Files.isDirectory(cwd.resolve("world"), LinkOption.NOFOLLOW_LINKS)
                || !save.equals(cwd.resolve("world"))
                || !(folder.equals(save) || folder.equals(save.resolve("dimensions/minecraft/overworld")))
                || Bukkit.getPort() != 31147 || !"127.0.0.1".equals(Bukkit.getIp())
                || Bukkit.getOnlineMode() || !"world".equals(world.getName())) {
                throw new SecurityException("Movement probe requires its isolated loopback world");
            }
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Cannot verify disposable world", failure);
        }
    }

    @EventHandler public void join(PlayerJoinEvent e) {
        bypass = e.getPlayer().addAttachment(plugin, "sharecontrol.bypass.protected-break", true);
    }

    void later(int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try { action.run(); }
            catch (Throwable ex) {
                plugin.getLogger().log(Level.SEVERE, "PROBE FAIL", ex);
                Bukkit.shutdown();
            }
        }, ticks);
    }

    void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
        plugin.getLogger().info("PASS " + name);
    }

    Block at(int x, int y, int z) { return world.getBlockAt(x,y,z); }
    Block lane(int x, int z) { return at(x,200,z); }
    byte[] record(String material) {
        return BlockMarkFixture.v1(material, new UUID(1, 2));
    }
    byte[] revisedRecord(String material, long builder, long revision) {
        return BlockMarkFixture.v2(material, new UUID(1, builder), new UUID(2, revision));
    }
    byte[] bytes(Block b) {
        return b.getChunk().getPersistentDataContainer().get(BlockMarkFixture.key(b),PersistentDataType.BYTE_ARRAY);
    }
    void put(Block b, byte[] bytes) {
        b.getChunk().getPersistentDataContainer().set(BlockMarkFixture.key(b),PersistentDataType.BYTE_ARRAY,bytes);
    }
    void mark(Block b) { put(b,record(b.getType().getKey().getKey())); }
    boolean marked(Block b, String material) { return Arrays.equals(bytes(b),record(material)); }
    boolean empty(Block b) { return bytes(b) == null; }
    int itemCount(Location center, double radius, Material material) {
        return world.getNearbyEntities(center,radius,radius,radius).stream()
            .filter(e -> e instanceof Item)
            .map(e -> ((Item)e).getItemStack())
            .filter(s -> s.getType()==material).mapToInt(s -> s.getAmount()).sum();
    }
    int xpCount(Location center, double radius) {
        return world.getNearbyEntities(center,radius,radius,radius).stream()
            .filter(e -> e instanceof ExperienceOrb)
            .mapToInt(e -> ((ExperienceOrb)e).getExperience()).sum();
    }
    long journalCount(int z) {
        return journalCount(132,z);
    }
    long journalCount(int x, int z) {
        return lane(x,z).getChunk().getPersistentDataContainer().getKeys().stream()
            .filter(k -> k.getNamespace().equals("sharecontrol") && k.getKey().startsWith("movement_")).count();
    }
    boolean journal(int z) { return journalCount(z)>0; }
    void load(int x, int z) { world.setChunkForceLoaded(x >> 4,z >> 4,true); }

    void piston(int x, int z, boolean sticky) {
        load(x,z); load(x+4,z);
        for (int dx=-1;dx<=5;dx++) {
            at(x+dx,199,z).setType(Material.STONE,false);
            lane(x+dx,z).setType(Material.AIR,false);
            at(x+dx,198,z).setType(Material.AIR,false);
        }
        var data = (Directional)(sticky ? Material.STICKY_PISTON : Material.PISTON).createBlockData();
        data.setFacing(BlockFace.EAST);
        lane(x,z).setBlockData(data,false);
    }
    void power(int x, int z, boolean on) {
        at(x,199,z).setType(on ? Material.REDSTONE_BLOCK : Material.STONE,true);
    }
    void chain(int x, int z) {
        lane(x+1,z).setType(Material.STONE,false);
        lane(x+2,z).setType(Material.GLASS,false);
        lane(x+3,z).setType(Material.DIRT,false);
        mark(lane(x+1,z));
    }

    Player nearby(int z) {
        Player player=Bukkit.getOnlinePlayers().iterator().next();
        player.setOp(false);
        player.setAllowFlight(true);
        player.setFlying(true);
        player.teleport(new Location(world,140,203,z+0.5));
        return player;
    }

    void bedPair(int x, int y, int z) {
        var foot=(Bed)Material.WHITE_BED.createBlockData();
        foot.setFacing(BlockFace.SOUTH); foot.setPart(Bed.Part.FOOT);
        var head=(Bed)Material.WHITE_BED.createBlockData();
        head.setFacing(BlockFace.SOUTH); head.setPart(Bed.Part.HEAD);
        at(x,y-1,z).setType(Material.STONE,false); at(x,y-1,z+1).setType(Material.STONE,false);
        at(x,y,z).setBlockData(foot,false); at(x,y,z+1).setBlockData(head,false);
        byte[] mark=revisedRecord("white_bed",33,303);
        put(at(x,y,z),mark); put(at(x,y,z+1),mark);
    }
}
