// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Piston;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable, in-world Paper probe. It never runs against an existing server. */
public final class Probe extends JavaPlugin implements Listener {
    private static final boolean PULSE_STRICT = true;
    private World world;
    private int checks;
    private int blast = -1;
    private TNTPrimed blastTnt;
    private EntityExplodeEvent blastEvent;
    private boolean cancelBlast, addedLate;
    private boolean restarting;
    private NamespacedKey savedJournalKey;
    private byte[] savedJournalBytes;
    private boolean competingPush;
    private boolean pendingBlast;
    private boolean pendingBlastSeen;
    private boolean rewardActive;
    private boolean rewardCancel;
    private TNTPrimed rewardTnt;
    private EntityExplodeEvent rewardEvent;
    private boolean rewardSeen;
    private Block growthAddition;
    private int rewardX;
    private final Map<Integer,Integer> torchSpawns = new HashMap<>();
    private final Map<Integer,Integer> torchXp = new HashMap<>();
    private final Map<Material,Integer> rewardSpawns = new HashMap<>();
    private int rewardXp;
    private boolean bedBlastActive, bedBlastSeen, bedBlastCancelled;
    private int bedBlastX;
    private final Map<Integer,Integer> lateCancels = new HashMap<>();
    private final Map<Integer,Integer> pulses = new HashMap<>();
    private PermissionAttachment bypass;
    private final Map<Integer,Integer> extendsSeen = new HashMap<>();
    private final Map<Integer,Integer> extendCancelled = new HashMap<>();
    private final Map<Integer,Integer> retractsSeen = new HashMap<>();
    private final Map<Integer,Integer> blastsSeen = new HashMap<>();
    private final Map<Integer,Integer> mixedSeen = new HashMap<>();
    private final Map<Integer,Integer> blastSources = new HashMap<>();

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        verifyDisposable();
        Bukkit.getPluginManager().registerEvents(this, this);
        later(10, () -> {
            try {
                String phase = java.nio.file.Files.readString(java.nio.file.Path.of("phase")).trim();
                if (phase.equals("first")) first();
                else if (phase.equals("crash")) interruptMovement();
                else if (phase.equals("restart")) { load(132,139); power(132,139,false); restart(); }
                else throw new IllegalStateException("unknown phase " + phase);
            } catch (Exception ex) { throw new RuntimeException(ex); }
        });
    }

    private void verifyDisposable() {
        try {
            Path root = Path.of("/work/movement").toRealPath();
            Path cwd = Path.of(".").toRealPath();
            Path marker = cwd.resolve(".disposable-movement-probe");
            Path folder = world.getWorldFolder().toPath().toRealPath();
            Path save = cwd.resolve("world").toRealPath();
            getLogger().info("Checking disposable world " + folder + " name=" + world.getName()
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
        bypass = e.getPlayer().addAttachment(this, "sharecontrol.bypass.protected-break", true);
    }

    private void later(int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try { action.run(); }
            catch (Throwable ex) {
                getLogger().log(Level.SEVERE, "PROBE FAIL", ex);
                Bukkit.shutdown();
            }
        }, ticks);
    }

    private void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
        getLogger().info("PASS " + name);
    }

    private Block at(int x, int y, int z) { return world.getBlockAt(x,y,z); }
    private Block lane(int x, int z) { return at(x,200,z); }
    private NamespacedKey key(Block b) {
        return new NamespacedKey("sharecontrol","block_mark_" + b.getX() + "_" + b.getY() + "_" + b.getZ());
    }
    private byte[] record(String material) {
        byte[] s = material.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(26+s.length).putInt(0x5343424d).putInt(1)
            .putShort((short)s.length).put(s).putLong(1).putLong(2).array();
    }
    private byte[] revisedRecord(String material, long builder, long revision) {
        byte[] s=material.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(42+s.length).putInt(0x5343424d).putInt(2)
            .putShort((short)s.length).put(s).putLong(1).putLong(builder).putLong(2).putLong(revision).array();
    }
    private byte[] bytes(Block b) {
        return b.getChunk().getPersistentDataContainer().get(key(b),PersistentDataType.BYTE_ARRAY);
    }
    private void put(Block b, byte[] bytes) {
        b.getChunk().getPersistentDataContainer().set(key(b),PersistentDataType.BYTE_ARRAY,bytes);
    }
    private void mark(Block b) { put(b,record(b.getType().getKey().getKey())); }
    private boolean marked(Block b, String material) { return Arrays.equals(bytes(b),record(material)); }
    private boolean empty(Block b) { return bytes(b) == null; }
    private int itemCount(Location center, double radius, Material material) {
        return world.getNearbyEntities(center,radius,radius,radius).stream()
            .filter(e -> e instanceof Item)
            .map(e -> ((Item)e).getItemStack())
            .filter(s -> s.getType()==material).mapToInt(s -> s.getAmount()).sum();
    }
    private int xpCount(Location center, double radius) {
        return world.getNearbyEntities(center,radius,radius,radius).stream()
            .filter(e -> e instanceof ExperienceOrb)
            .mapToInt(e -> ((ExperienceOrb)e).getExperience()).sum();
    }
    private long journalCount(int z) {
        return journalCount(132,z);
    }
    private long journalCount(int x, int z) {
        return lane(x,z).getChunk().getPersistentDataContainer().getKeys().stream()
            .filter(k -> k.getNamespace().equals("sharecontrol") && k.getKey().startsWith("movement_")).count();
    }
    private boolean journal(int z) { return journalCount(z)>0; }
    private void load(int x, int z) { world.setChunkForceLoaded(x >> 4,z >> 4,true); }

    private void piston(int x, int z, boolean sticky) {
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
    private void power(int x, int z, boolean on) {
        at(x,199,z).setType(on ? Material.REDSTONE_BLOCK : Material.STONE,true);
    }
    private void chain(int x, int z) {
        lane(x+1,z).setType(Material.STONE,false);
        lane(x+2,z).setType(Material.GLASS,false);
        lane(x+3,z).setType(Material.DIRT,false);
        mark(lane(x+1,z));
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void addGrowthTarget(org.bukkit.event.world.StructureGrowEvent event) {
        if (growthAddition != null) event.getBlocks().add(growthAddition.getState());
    }

    private void checkEffectBoundaries(Player player) {
        load(708, 120);
        Block ordinary = lane(708, 120), protectedBlock = lane(709, 120);
        ordinary.setType(Material.DIRT, false);
        protectedBlock.setType(Material.STONE, false);
        mark(protectedBlock);
        for (boolean late : new boolean[]{false, true}) {
            var targets = new java.util.ArrayList<>(java.util.List.of(ordinary.getState()));
            var growth = new org.bukkit.event.world.StructureGrowEvent(
                ordinary.getLocation(), org.bukkit.TreeType.TREE, false, null, targets);
            growthAddition = late ? protectedBlock : null;
            Bukkit.getPluginManager().callEvent(growth);
            growthAddition = null;
            check(growth.isCancelled() == late && growth.getBlocks().size() == (late ? 2 : 1)
                && marked(protectedBlock, "stone") && empty(ordinary), "growth final list late=" + late);
        }

        Creeper creeper = world.spawn(ordinary.getLocation(), Creeper.class, c -> c.setAI(false));
        try {
            for (int y : new int[]{world.getMinHeight() - 1, world.getMaxHeight()}) {
                Block outside = at(ordinary.getX(), y, ordinary.getZ());
                for (var source : java.util.List.<org.bukkit.entity.Entity>of(player, creeper)) {
                    var blocks = new java.util.ArrayList<>(java.util.List.of(ordinary, outside));
                    var event = new EntityExplodeEvent(source, ordinary.getLocation(), blocks, 1.0f,
                        org.bukkit.ExplosionResult.DESTROY);
                    Bukkit.getPluginManager().callEvent(event);
                    check(event.isCancelled() == (source == creeper) && blocks.size() == 2,
                        "height y=" + y + " selective=" + (source == creeper));
                }
            }
        } finally {
            creeper.remove();
        }
    }

    private void first() {
        // Require an actual nearby player with the bypass permission in one control.
        if (Bukkit.getOnlinePlayers().isEmpty()) { later(10,this::first); return; }
        var player = nearby(130);
        checkEffectBoundaries(player);
        check(player.hasPermission("sharecontrol.bypass.protected-break"),"nearby bypass granted");
        piston(132,130,true); chain(132,130); power(132,130,true);
        later(20, () -> {
            check(extendsSeen.getOrDefault(130,0)>0,"native extend observed");
            check(lane(133,130).getType()==Material.PISTON_HEAD &&
                lane(134,130).getType()==Material.STONE && lane(135,130).getType()==Material.GLASS &&
                lane(136,130).getType()==Material.DIRT,"overlapping chain moved");
            check(empty(lane(133,130)) && marked(lane(134,130),"stone") &&
                empty(lane(135,130)) && empty(lane(136,130)),"mark follows source once");
            power(132,130,false);
            later(20, () -> {
                check(retractsSeen.getOrDefault(130,0)>0,"native retract observed");
                check(lane(133,130).getType()==Material.STONE &&
                    lane(134,130).getType()==Material.AIR &&
                    marked(lane(133,130),"stone") && empty(lane(134,130)),"sticky pull restores mark");
                check(savedJournalKey!=null && savedJournalBytes!=null && journalCount(130)==0,
                    "capture actual retract journal after successful settlement");
                lane(132,130).getChunk().getPersistentDataContainer()
                    .set(savedJournalKey,PersistentDataType.BYTE_ARRAY,savedJournalBytes);
                bypass.setPermission("sharecontrol.bypass.protected-break",false);
                check(!player.hasPermission("sharecontrol.bypass.protected-break"),"nearby bypass denied");
                piston(132,131,true); chain(132,131); power(132,131,true);
                later(20, () -> {
                    check(lane(134,131).getType()==Material.STONE && marked(lane(134,131),"stone"),
                        "chain without bypass moved");
                    power(132,131,false);
                    player.teleport(new Location(world,1000,220,1000));
                    later(100,() -> unloadAndFailures(0));
                });
            });
        });
    }
    private Player nearby(int z) {
        Player player=Bukkit.getOnlinePlayers().iterator().next();
        player.setOp(false);
        player.setAllowFlight(true);
        player.setFlying(true);
        player.teleport(new Location(world,140,203,z+0.5));
        return player;
    }
    private void unloadAndFailures(int attempt) {
        world.setChunkForceLoaded(8,8,false);
        boolean unloaded = world.unloadChunk(8,8,true);
        if ((!unloaded || world.isChunkLoaded(8,8)) && attempt<20) {
            later(20,() -> unloadAndFailures(attempt+1));
            return;
        }
        check(!world.isChunkLoaded(8,8),"same chunk saved and unloaded");
        load(133,130);
        check(lane(133,130).getType()==Material.STONE && marked(lane(133,130),"stone"),
            "mark survives chunk reload");
        later(5,this::beginFailures);
    }
    private void beginFailures() {
        check(journalCount(130)==0 && marked(lane(133,130),"stone") && empty(lane(134,130)),
            "already applied batch replays once after chunk reload");
        nearby(132);
        // A later listener cancels the real event after ShareControl has planned it.
        piston(132,132,true); chain(132,132); power(132,132,true);
        piston(132,133,true); chain(132,133);
        byte[] unknown = record("stone"); unknown[7]=30; put(lane(133,133),unknown);
        power(132,133,true);
        piston(142,134,true); // Crosses x=143 to x=144.
        lane(143,134).setType(Material.STONE,false); mark(lane(143,134)); power(142,134,true);
        piston(132,135,true); lane(133,135).setType(Material.STONE,false);
        at(134,199,135).setType(Material.STONE,false); lane(134,135).setType(Material.TORCH,false);
        power(132,135,true);
        piston(132,129,true); lane(133,129).setType(Material.STONE,false);
        lane(134,129).setType(Material.TORCH,false);
        mark(lane(133,129)); power(132,129,true);
        piston(132,136,true); lane(133,136).setType(Material.STONE,false);
        at(134,199,136).setType(Material.STONE,false); lane(134,136).setType(Material.TORCH,false);
        mark(lane(133,136)); mark(lane(134,136)); power(132,136,true);
        later(8, () -> {
            check(extendsSeen.getOrDefault(132,0)>0 && lane(133,132).getType()==Material.STONE &&
                marked(lane(133,132),"stone") && lane(134,132).getType()==Material.GLASS,"cancelled chain intact");
            check(extendsSeen.getOrDefault(133,0)>0 && lane(133,133).getType()==Material.STONE &&
                Arrays.equals(bytes(lane(133,133)),unknown) && lane(134,133).getType()==Material.GLASS,
                "unknown record blocks whole chain");
            check(extendsSeen.getOrDefault(134,0)>0 && lane(143,134).getType()==Material.STONE &&
                marked(lane(143,134),"stone") && lane(144,134).getType()==Material.AIR && empty(lane(144,134)),
                "cross chunk chain rejected intact");
            check(lane(134,135).getType()==Material.STONE && empty(lane(134,135)) &&
                empty(lane(133,135)),"ordinary break-only torch and unmarked push");
            check(lane(133,129).getType()==Material.STONE && marked(lane(133,129),"stone") &&
                lane(134,129).getType()==Material.TORCH && empty(lane(134,129)) &&
                torchSpawns.getOrDefault(129,0)==0 && torchXp.getOrDefault(129,0)==0,
                "ordinary torch cannot pay before marked transfer");
            check(lane(133,136).getType()==Material.STONE && marked(lane(133,136),"stone") &&
                lane(134,136).getType()==Material.TORCH && marked(lane(134,136),"torch"),
                "marked break-only torch blocks chain");
            Location torchArea=new Location(world,134.5,200.5,135.5);
            int live=itemCount(torchArea,4,Material.TORCH), xp=xpCount(torchArea,4);
            check(torchSpawns.getOrDefault(135,0)==1 && torchSpawns.getOrDefault(136,0)==0 &&
                torchXp.getOrDefault(135,0)==0 && torchXp.getOrDefault(136,0)==0 && live==1 && xp==0,
                "ordinary break-only torch drops once and vetoed torch adds no items or XP live=" + live +
                " xp=" + xp + " spawned=" + torchSpawns);
            noPull();
        });
    }
    private void noPull() {
        piston(132,137,true); power(132,137,true);
        piston(132,138,true); power(132,138,true);
        later(12, () -> {
            lane(134,137).setType(Material.OBSIDIAN,false);
            lane(134,138).setType(Material.OBSIDIAN,false);
            mark(lane(133,137)); // Deliberately stale head record protects the head.
            power(132,137,false); power(132,138,false);
            later(20, () -> {
                check(lane(132,137).getType()==Material.STICKY_PISTON &&
                    ((Piston)lane(132,137).getBlockData()).isExtended() &&
                    lane(133,137).getType()==Material.PISTON_HEAD && marked(lane(133,137),"piston_head"),
                    "no-pull marked head remains protected");
                check(lane(132,138).getType()==Material.STICKY_PISTON &&
                    !((Piston)lane(132,138).getBlockData()).isExtended() && lane(133,138).getType()==Material.AIR,
                    "no-pull ordinary control retracts");
                cancelledPull();
            });
        });
    }
    private void cancelledPull() {
        piston(132,142,true); chain(132,142); power(132,142,true);
        later(20, () -> {
            check(lane(134,142).getType()==Material.STONE && marked(lane(134,142),"stone"),
                "sticky cancellation precondition");
            var sideways=(Directional)Material.PISTON.createBlockData();
            sideways.setFacing(BlockFace.SOUTH);
            lane(133,140).setBlockData(sideways,false);
            lane(133,141).setType(Material.GLASS,false);
            power(132,142,false);
            later(20, () -> {
                check(retractsSeen.getOrDefault(142,0)>0 &&
                    lane(132,142).getType()==Material.STICKY_PISTON &&
                    ((Piston)lane(132,142).getBlockData()).isExtended() &&
                    lane(133,142).getType()==Material.PISTON_HEAD &&
                    lane(134,142).getType()==Material.STONE && marked(lane(134,142),"stone"),
                    "cancelled sticky pull preserves base, head, payload and mark");
                check(competingPush && lane(133,141).getType()==Material.GLASS &&
                    lane(133,140).getType()==Material.PISTON && !((Piston)lane(133,140).getBlockData()).isExtended(),
                    "same-tick competing push cannot occupy cancelled head seen="+competingPush+" base="+lane(133,140).getBlockData()+" payload="+lane(133,141).getType());
                power(133,140,false);
                lane(133,140).setType(Material.AIR,false);
                lane(133,141).setType(Material.AIR,false);
                complexLanes(182,() -> specialLanes(190,this::faults));
            });
        });
    }
    private void complexLanes(int z, Runnable next) {
        piston(164,z,true);
        lane(165,z).setType(Material.STONE,false);
        lane(166,z).setType(Material.STONE,false);
        lane(167,z).setType(Material.GLASS,false);
        byte[] first=revisedRecord("stone",11,101), second=revisedRecord("stone",22,202);
        put(lane(165,z),first); put(lane(166,z),second);
        power(164,z,true);
        int fenceZ=z+12;
        piston(164,fenceZ,true);
        lane(165,fenceZ).setType(Material.STONE,false);
        var fence=(Waterlogged)Material.OAK_FENCE.createBlockData();
        fence.setWaterlogged(true);
        lane(166,fenceZ).setBlockData(fence,false);
        String fenceData=lane(166,fenceZ).getBlockData().getAsString();
        mark(lane(165,fenceZ)); power(164,fenceZ,true);
        later(10, () -> {
            check(lane(166,z).getType()==Material.STONE && Arrays.equals(bytes(lane(166,z)),first) &&
                lane(167,z).getType()==Material.STONE && Arrays.equals(bytes(lane(167,z)),second) &&
                lane(168,z).getType()==Material.GLASS && empty(lane(165,z)) && empty(lane(168,z)),
                "overlap preserves distinct builders and revisions");
            String fenceActual=lane(166,fenceZ).getBlockData().getAsString();
            check(extendsSeen.getOrDefault(fenceZ,0)>0 && lane(165,fenceZ).getType()==Material.STONE &&
                marked(lane(165,fenceZ),"stone") && fenceActual.equals(fenceData) &&
                lane(167,fenceZ).getType()==Material.AIR && empty(lane(167,fenceZ)) && journalCount(164,fenceZ)==0,
                "waterlogged fence veto preserves whole chain expected=" + fenceData + " actual=" + fenceActual +
                " source=" + lane(165,fenceZ).getBlockData().getAsString() +
                " dest=" + lane(167,fenceZ).getBlockData().getAsString() +
                " events=" + extendsSeen.getOrDefault(fenceZ,0) +
                " cancelled=" + extendCancelled.getOrDefault(fenceZ,0));
            power(164,z,false);
            later(10, () -> {
                check(lane(165,z).getType()==Material.STONE && Arrays.equals(bytes(lane(165,z)),first) &&
                    Arrays.equals(bytes(lane(167,z)),second) && empty(lane(166,z)),
                    "overlap sticky pull preserves other attribution");
                bedBreak(z+4,next);
            });
        });
    }
    private void bedPair(int x, int y, int z) {
        var foot=(Bed)Material.WHITE_BED.createBlockData();
        foot.setFacing(BlockFace.SOUTH); foot.setPart(Bed.Part.FOOT);
        var head=(Bed)Material.WHITE_BED.createBlockData();
        head.setFacing(BlockFace.SOUTH); head.setPart(Bed.Part.HEAD);
        at(x,y-1,z).setType(Material.STONE,false); at(x,y-1,z+1).setType(Material.STONE,false);
        at(x,y,z).setBlockData(foot,false); at(x,y,z+1).setBlockData(head,false);
        byte[] mark=revisedRecord("white_bed",33,303);
        put(at(x,y,z),mark); put(at(x,y,z+1),mark);
    }
    private void bedBreak(int z, Runnable next) {
        piston(164,z,true);
        lane(165,z).setType(Material.STONE,false);
        mark(lane(165,z));
        bedPair(166,200,z);
        String foot=lane(166,z).getBlockData().getAsString();
        String head=lane(166,z+1).getBlockData().getAsString();
        power(164,z,true);
        later(8, () -> {
            byte[] bed=revisedRecord("white_bed",33,303);
            check(extendsSeen.getOrDefault(z,0)>0 && lane(165,z).getType()==Material.STONE &&
                marked(lane(165,z),"stone") && lane(166,z).getBlockData().getAsString().equals(foot) &&
                lane(166,z+1).getBlockData().getAsString().equals(head) &&
                Arrays.equals(bytes(lane(166,z)),bed) && Arrays.equals(bytes(lane(166,z+1)),bed) &&
                lane(167,z).getType()==Material.AIR && journalCount(164,z)==0,
                "marked chain and break-only bed veto preserves both halves");
            next.run();
        });
    }
    private void specialLanes(int z, Runnable next) {
        byte[] mark=revisedRecord("stone",44,404);
        piston(164,z,true);
        lane(165,z).setType(Material.STONE,false); put(lane(165,z),mark);
        power(164,z,true);
        piston(164,z+2,false);
        lane(165,z+2).setType(Material.STONE,false); put(lane(165,z+2),mark);
        power(164,z+2,true);
        later(30, () -> {
            pulseResult(z,mark,true);
            pulseResult(z+2,mark,false);
            int cancelled=z+1;
            piston(164,z+9,false);
            power(164,z+9,true);
            piston(164,cancelled,true);
            lane(165,cancelled).setType(Material.STONE,false); put(lane(165,cancelled),mark);
            power(164,cancelled,true);
            later(15, () -> {
                check(lane(166,cancelled).getType()==Material.STONE &&
                    Arrays.equals(bytes(lane(166,cancelled)),mark),"late-cancel pull precondition");
                check(lane(165,z+9).getType()==Material.PISTON_HEAD,"mature normal head before cancellation");
                power(164,z+9,false);
                power(164,cancelled,false);
                later(20, () -> {
                    check(retractsSeen.getOrDefault(z+9,0)>0 && lane(165,z+9).getType()==Material.AIR,
                        "HIGHEST edit of mature normal head survives cancellation");
                    check(lateCancels.getOrDefault(cancelled,0)>0 &&
                        lane(164,cancelled).getType()==Material.STICKY_PISTON &&
                        ((Piston)lane(164,cancelled).getBlockData()).isExtended() &&
                        lane(165,cancelled).getType()==Material.PISTON_HEAD &&
                        lane(166,cancelled).getType()==Material.STONE &&
                        Arrays.equals(bytes(lane(166,cancelled)),mark) && empty(lane(165,cancelled)) &&
                        journalCount(164,cancelled)==0,
                        "late MONITOR cancellation preserves extended base, head, mark and clears journal");
                    next.run();
                });
            });
        });
    }
    private void pulseResult(int z, byte[] mark, boolean sticky) {
        Block base=lane(164,z), a=lane(165,z), b=lane(166,z);
        boolean retracted=base.getBlockData() instanceof Piston p && !p.isExtended() &&
            base.getType()==(sticky ? Material.STICKY_PISTON : Material.PISTON);
        boolean first=a.getType()==Material.STONE && b.getType()==Material.AIR &&
            Arrays.equals(bytes(a),mark) && empty(b);
        boolean second=a.getType()==Material.AIR && b.getType()==Material.STONE &&
            empty(a) && Arrays.equals(bytes(b),mark);
        long journals=journalCount(164,z);
        boolean ok=pulses.getOrDefault(z,0)>0 && retracted && (first || second) && journals==0;
        String result="rapid pulse sticky=" + sticky + " base=" + base.getBlockData().getAsString() +
            " source=" + a.getBlockData().getAsString() + " destination=" + b.getBlockData().getAsString() +
            " sourceMark=" + !empty(a) + " destinationMark=" + !empty(b) + " journals=" + journals;
        getLogger().info("PULSE " + result);
        if (PULSE_STRICT || ok) check(ok,result);
        else getLogger().warning("PULSE OBSERVATION " + result);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void pulse(BlockPistonExtendEvent e) {
        int z=e.getBlock().getZ();
        if (e.getBlock().getX()!=164 || e.getBlock().getY()!=200 ||
            (z!=190 && z!=192 && z!=220 && z!=222) || e.isCancelled()) return;
        if (pulses.putIfAbsent(z,1)==null) later(1,() -> power(164,z,false));
    }
    @EventHandler(priority=EventPriority.MONITOR) public void lateCancel(BlockPistonRetractEvent e) {
        int z=e.getBlock().getZ();
        if (e.getBlock().getX()!=164 || e.getBlock().getY()!=200 || (z!=191 && z!=221)) return;
        lateCancels.merge(z,1,Integer::sum);
        e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void itemSpawn(ItemSpawnEvent e) {
        var item=e.getEntity().getItemStack();
        Location l=e.getEntity().getLocation();
        int z=l.getBlockZ();
        if (item.getType()==Material.TORCH && l.getBlockY()>=198 && l.getBlockY()<=202) {
            torchSpawns.merge(z,item.getAmount(),Integer::sum);
        }
        if (rewardActive) rewardSpawns.merge(item.getType(),item.getAmount(),Integer::sum);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void entitySpawn(EntitySpawnEvent e) {
        if (!(e.getEntity() instanceof ExperienceOrb orb)) return;
        Location l=e.getEntity().getLocation();
        if (l.getBlockY()>=198 && l.getBlockY()<=202) {
            torchXp.merge(l.getBlockZ(),orb.getExperience(),Integer::sum);
        }
        if (rewardActive) rewardXp+=orb.getExperience();
    }
    private void faults() {
        piston(132,139,true); chain(132,139);
        piston(132,140,true); chain(132,140);
        power(132,139,true); power(132,140,true);
        later(25, () -> {
            check(journalCount(139)==2,"both incomplete intents remain in chunk");
            check(lane(134,139).getType()==Material.OBSIDIAN && journal(139),
                "partial world outcome retains journal");
            check(bytes(lane(133,140))!=null && bytes(lane(133,140))[7]==30 && journal(140),
                "unknown mark retains journal and original bytes");
            pendingBlast=true;
            world.createExplosion(new Location(world,136.5,200.5,139.5),3,false,true);
            pendingBlast=false;
            check(pendingBlastSeen && lane(135,139).getType()==Material.GLASS &&
                journalCount(139)==2,"pending journal protects its affected blocks from blast");
            doBlast(0);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void extend(BlockPistonExtendEvent e) {
        int z=e.getBlock().getZ();
        if (e.getBlock().getY()!=200) return;
        if(e.getBlock().getX()==133 && z==140 && lane(133,142).getType().isAir()) {
            competingPush=true;
            getLogger().info("COMPETING tick=" + Bukkit.getCurrentTick() + " cancel="+e.isCancelled());
        }
        extendsSeen.merge(z,1,Integer::sum);
        if (z==132) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void fault(BlockPistonExtendEvent e) {
        int z=e.getBlock().getZ();
        if (e.getBlock().getX()==180 && z==252 && !e.isCancelled()) {
            later(1,() -> lane(182,252).setType(Material.OBSIDIAN,false));
        }
        if (e.getBlock().getY()==200 && e.isCancelled()) extendCancelled.merge(z,1,Integer::sum);
        if (e.isCancelled() || e.getBlock().getY()!=200 || (z!=139 && z!=140)) return;
        later(1, () -> {
            if (z==139) lane(134,z).setType(Material.OBSIDIAN,false);
            else { byte[] unknown=record("stone"); unknown[7]=30; put(lane(133,z),unknown); }
        });
    }
    @EventHandler(priority=EventPriority.MONITOR) public void captureRetract(BlockPistonRetractEvent e) {
        if (e.getBlock().getY()!=200 || e.getBlock().getZ()!=130 || e.isCancelled()) return;
        var storage=e.getBlock().getChunk().getPersistentDataContainer();
        for (NamespacedKey key: storage.getKeys()) {
            if (key.getNamespace().equals("sharecontrol") && key.getKey().startsWith("movement_")) {
                savedJournalKey=key;
                savedJournalBytes=storage.get(key,PersistentDataType.BYTE_ARRAY);
            }
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void retract(BlockPistonRetractEvent e) {
        if (e.getBlock().getY()==200) {
            retractsSeen.merge(e.getBlock().getZ(),1,Integer::sum);
            if (e.getBlock().getX()==164 && (e.getBlock().getZ()==199 || e.getBlock().getZ()==229)) {
                e.setCancelled(true);
                lane(165,e.getBlock().getZ()).setType(Material.AIR,false);
            }
            if (e.getBlock().getZ()==142) {
                e.setCancelled(true);
                getLogger().info("CANCEL competing target " + lane(133,142).getType() + " tick=" + Bukkit.getCurrentTick());
                power(133,140,true);
            }
        }
    }

    private void doBlast(int index) {
        if (index==6) {
            blast=-1;
            doRewards(0); return;
        }
        blast=index;
        addedLate=false;
        cancelBlast=(index % 2)==1;
        int x=200+index*24, y=240, z=200;
        Player player=Bukkit.getOnlinePlayers().iterator().next();
        boolean allowBypass=((index/2)%2==0) != restarting;
        bypass.setPermission("sharecontrol.bypass.protected-break",allowBypass);
        player.setFlying(true);
        player.teleport(new Location(world,x+8,y+1,z+0.5));
        check(player.hasPermission("sharecontrol.bypass.protected-break")==allowBypass,
            "nearby blast bypass=" + allowBypass + " " + index);
        for (int dx=-6;dx<=6;dx++) for (int dz=-6;dz<=6;dz++) load(x+dx,z+dz);
        Block protectedBlock=at(x-1,y,z), ordinary=at(x+1,y,z);
        protectedBlock.setType(Material.GLASS,false); mark(protectedBlock);
        ordinary.setType(Material.GLASS,false);
        Block extra=at(x,240,210);extra.setType(Material.STONE,false);mark(extra);
        Location center=new Location(world,x+0.5,y+0.5,z+0.5);
        switch (index / 2) {
            case 0 -> blastTnt = world.spawn(center, TNTPrimed.class, t -> {
                t.setGravity(false);
                t.setFuseTicks(1);
                t.setYield(4);
            });
            case 1 -> world.spawn(center,Creeper.class,c -> { c.setGravity(false); c.setAI(false); c.setExplosionRadius(4); }).explode();
            case 2 -> world.createExplosion(center,4,false,true);
        }

        Runnable verify = () -> {
            check(blastsSeen.getOrDefault(index,0)>0,"native blast source " + (index/2) + " cancel=" + cancelBlast);
            check(blastSources.getOrDefault(index,-1)==index/2,"correct native event type " + index);
            check(mixedSeen.getOrDefault(index,0)>0,"mixed blast candidates " + index);
            check(protectedBlock.getType()==Material.GLASS && marked(protectedBlock,"glass"),"blast preserves mark " + index);
            check(ordinary.getType()==(cancelBlast ? Material.GLASS : Material.AIR) && empty(ordinary),
                "ordinary blast outcome " + index);
            check(addedLate && extra.getType()==Material.STONE && marked(extra,"stone"),"late marked list addition preserved " + index);
            doBlast(index+1);
        };

        if (blastTnt == null) {
            later(6, verify);
        } else {
            later(1, () -> awaitBlast(1, verify));
        }
    }

    private void awaitBlast(int elapsed, Runnable verify) {
        if (blastEvent != null) {
            if (blastEvent.isCancelled() != cancelBlast) {
                throw new AssertionError("Unexpected final cancellation for " + blastTnt.getUniqueId());
            }

            blastTnt = null;
            blastEvent = null;
            verify.run();
            return;
        }

        if (elapsed >= 100) {
            throw new AssertionError("Missing LOWEST explosion after " + elapsed + " ticks, restart="
                + restarting + " index=" + blast + " id=" + blastTnt.getUniqueId()
                + " age=" + blastTnt.getTicksLived() + " fuse=" + blastTnt.getFuseTicks());
        }

        later(1, () -> awaitBlast(elapsed + 1, verify));
    }

    private void observeBlast(java.util.List<Block> blocks, int source) {
        if (blast<0) return;
        int x=200+blast*24;
        blastsSeen.merge(blast,1,Integer::sum);
        blastSources.put(blast,source);
        if (blocks.contains(at(x-1,240,200)) && blocks.contains(at(x+1,240,200))) {
            mixedSeen.merge(blast,1,Integer::sum);
        }
    }
    @EventHandler(priority=EventPriority.LOWEST) public void blastBlocks(BlockExplodeEvent e) {
        getLogger().info("BLOCK SOURCE " + (e.getExplodedBlockState()==null ? "none" : e.getExplodedBlockState().getType()));
        if (bedBlastActive && e.blockList().contains(at(bedBlastX,240,320)) &&
            e.blockList().contains(at(bedBlastX+2,240,320))) bedBlastSeen=true;
        if (pendingBlast && e.blockList().contains(lane(135,139))) pendingBlastSeen=true;
        if (blastTnt == null) {
            observeBlast(e.blockList(),2);
        }
    }
    @EventHandler(priority=EventPriority.LOWEST) public void blastEntities(EntityExplodeEvent e) {
        if (isRewardExplosion(e)) {
            rewardEvent = e;
            rewardSeen = e.blockList().contains(at(rewardX-1,240,300)) && e.blockList().contains(at(rewardX+1,240,300));
            getLogger().info("Reward LOWEST id=" + rewardTnt.getUniqueId() + " tick=" + Bukkit.getCurrentTick()
                + " both=" + rewardSeen);
        }

        if (blastTnt != null) {
            if (!blastTnt.getUniqueId().equals(e.getEntity().getUniqueId())) {
                return;
            }

            blastEvent = e;
        }

        int source=e.getEntity() instanceof TNTPrimed ? 0 : e.getEntity() instanceof Creeper ? 1 : -1;
        observeBlast(e.blockList(),source);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void cancelBlocks(BlockExplodeEvent e) {
        if (bedBlastActive) e.blockList().remove(at(bedBlastX,240,321));
        if (blast >= 0 && blastTnt == null) {
            addedLate=e.blockList().add(at(200+blast*24,240,210));
            if(cancelBlast) e.setCancelled(true);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR) public void finishBedBlast(BlockExplodeEvent e) {
        if (bedBlastActive) bedBlastCancelled=e.isCancelled() && !e.blockList().contains(at(bedBlastX,240,321));
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void cancelEntities(EntityExplodeEvent e) {
        if (isRewardExplosion(e)) {
            e.setYield(1.0f);
            if (rewardCancel) e.setCancelled(true);
        }

        if (blast >= 0 && (blastTnt == null || blastEvent == e)) {
            addedLate=e.blockList().add(at(200+blast*24,240,210));
            if(cancelBlast) e.setCancelled(true);
        }
    }

    private boolean isRewardExplosion(EntityExplodeEvent event) {
        return rewardActive && rewardTnt != null && rewardTnt.getUniqueId().equals(event.getEntity().getUniqueId());
    }

    private void awaitReward(int elapsed, Runnable verify) {
        if (rewardEvent != null) {
            verify.run();
        } else if (elapsed < 100) {
            later(1, () -> awaitReward(elapsed + 1, verify));
        } else {
            throw new AssertionError("Missing LOWEST reward explosion after " + elapsed + " ticks, restart="
                + restarting + " cancel=" + rewardCancel + " id=" + rewardTnt.getUniqueId() + " age=" + rewardTnt.getTicksLived() + " fuse=" + rewardTnt.getFuseTicks());
        }
    }

    private void doRewards(int index) {
        if (index==2) {
            bedBlast(); return;
        }
        int x=400+index*32+(restarting ? 80 : 0), y=240, z=300;
        rewardX=x;
        for (int dx=-6;dx<=6;dx++) for (int dz=-6;dz<=6;dz++) load(x+dx,z+dz);
        Block protectedBlock=at(x-1,y,z), ordinary=at(x+1,y,z);
        protectedBlock.setType(Material.OAK_PLANKS,false); mark(protectedBlock);
        ordinary.setType(Material.DIRT,false);
        Location center=new Location(world,x+0.5,y+0.5,z+0.5);
        rewardActive=true; rewardCancel=index==1; rewardSeen=false;
        rewardSpawns.clear(); rewardXp=0;
        rewardEvent = null;
        rewardTnt = world.spawn(center,TNTPrimed.class,t -> { t.setGravity(false); t.setFuseTicks(1); t.setYield(4); });
        getLogger().info("Reward spawn id=" + rewardTnt.getUniqueId() + " tick=" + Bukkit.getCurrentTick());
        later(1, () -> awaitReward(1, () -> {
            rewardActive=false;
            check(rewardEvent.isCancelled() == rewardCancel, "TNT final cancellation=" + rewardCancel);
            check(rewardSeen,"TNT reward event includes both blocks cancel=" + rewardCancel);
            check(protectedBlock.getType()==Material.OAK_PLANKS && marked(protectedBlock,"oak_planks"),
                "TNT preserves marked oak cancel=" + rewardCancel);
            check(ordinary.getType()==(rewardCancel ? Material.DIRT : Material.AIR) && empty(ordinary),
                "TNT ordinary dirt state cancel=" + rewardCancel);
            int liveDirt=itemCount(center,6,Material.DIRT), liveOak=itemCount(center,6,Material.OAK_PLANKS);
            int liveXp=xpCount(center,6);
            check(rewardSpawns.getOrDefault(Material.DIRT,0)==(rewardCancel ? 0 : 1) &&
                rewardSpawns.getOrDefault(Material.OAK_PLANKS,0)==0 && rewardXp==0 &&
                liveDirt==(rewardCancel ? 0 : 1) && liveOak==0 && liveXp==0,
                "TNT dirt drops, no protected items or XP cancel=" + rewardCancel +
                " spawned=" + rewardSpawns + " xp=" + rewardXp + " live=" + liveDirt + "/" + liveOak + "/" + liveXp);
            doRewards(index+1);
        }));
    }
    private void bedBlast() {
        int x=520+(restarting ? 32 : 0);
        for (int dx=-6;dx<=6;dx++) for (int dz=-6;dz<=6;dz++) load(x+dx,320+dz);
        bedPair(x,240,320);
        Block foot=at(x,240,320), head=at(x,240,321), ordinary=at(x+2,240,320);
        ordinary.setType(Material.DIRT,false);
        byte[] original=bytes(foot), unknown=bytes(head); unknown[7]=30; put(head,unknown);
        String footData=foot.getBlockData().getAsString(), headData=head.getBlockData().getAsString();
        bedBlastX=x; bedBlastActive=true; bedBlastSeen=false; bedBlastCancelled=false;
        world.createExplosion(new Location(world,x+1.5,240.5,320.5),4,false,true);
        bedBlastActive=false;
        check(bedBlastSeen && bedBlastCancelled && ordinary.getType()==Material.DIRT &&
            foot.getBlockData().getAsString().equals(footData) && head.getBlockData().getAsString().equals(headData) &&
            Arrays.equals(bytes(foot),original) && Arrays.equals(bytes(head),unknown),
            "unreadable bed counterpart outside explosion list cancels whole blast");
        getLogger().info("PROBE COMPLETE " + (restarting ? "restart " : "first ") + checks);
        Bukkit.shutdown();
    }

    private void recoveredConsumers() {
        Player player = Bukkit.getOnlinePlayers().iterator().next();
        var permission = player.addAttachment(this);
        permission.setPermission("sharecontrol.command.mark", true);
        permission.setPermission("sharecontrol.command.unmark", true);
        Block control = lane(182, 249);
        check(control.getType().isAir() && empty(control), "free control starts empty");
        control.setType(Material.GLASS, false);
        try {
            for (Block target : new Block[]{control, lane(183, 252)}) {
                boolean pending = target != control;
                Block source = target.getRelative(BlockFace.UP);
                check(source.getType().isAir() && target.getType() == Material.GLASS && empty(target),
                    "machine and command inputs");
                var data = (Directional)Material.DISPENSER.createBlockData();
                data.setFacing(BlockFace.DOWN);
                source.setBlockData(data, false);
                try {
                    var event = new io.papermc.paper.event.block.BlockPreDispenseEvent(
                        source, new org.bukkit.inventory.ItemStack(Material.STONE), 0);
                    Bukkit.getPluginManager().callEvent(event);
                    check(event.isCancelled() == pending, "registered machine veto pending=" + pending);
                } finally {
                    source.setType(Material.AIR, false);
                }

                player.teleport(target.getLocation().add(0.5, 2, 0.5).setDirection(new org.bukkit.util.Vector(0, -1, 0)));
                check(target.equals(player.getTargetBlockExact(5)) && player.performCommand("sc mark"),
                    "registered mark target pending=" + pending);
                check(empty(target) == pending, "registered mark result pending=" + pending);
                if (!pending) {
                    check(player.performCommand("sc unmark") && empty(target), "clear control mark");
                }
            }
        } finally {
            control.setType(Material.AIR, false);
            player.removeAttachment(permission);
        }
    }

    private void interruptMovement() {
        piston(180,252,true);
        chain(180,252);
        power(180,252,true);
        later(15,() -> {
            check(journalCount(180,252)==1 && lane(182,252).getType()==Material.OBSIDIAN &&
                marked(lane(181,252),"stone"),"new interrupted movement before abrupt stop");
            check(Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"minecraft:save-all flush"),"flush accepted");
            getLogger().info("PROBE COMPLETE crash " + checks);
            later(10,() -> {
                verifyDisposable();
                Runtime.getRuntime().halt(73);
            });
        });
    }

    private void restart() {
        if (Bukkit.getOnlinePlayers().isEmpty()) { later(10,this::restart); return; }
        restarting=true;
        load(180,252);
        check(journalCount(180,252)==1 && lane(182,252).getType()==Material.OBSIDIAN &&
            marked(lane(181,252),"stone"),"abrupt stop preserves partial world, mark and journal");
        recoveredConsumers();
        lane(182,252).setType(Material.STONE,false);
        Player player=nearby(141);
        check(player.hasPermission("sharecontrol.bypass.protected-break"),"dismantle nearby bypass granted");
        load(132,139); load(132,140);
        later(8, () -> repairSavedMovements(player));
    }

    private void repairSavedMovements(Player player) {
        check(journalCount(139)==2,"both incomplete journals survive saved restart");
        check(lane(133,130).getType()==Material.STONE && marked(lane(133,130),"stone") &&
            empty(lane(134,130)),"successful mark survives saved restart");
        check(lane(132,139).getBlockData() instanceof Piston p && p.isExtended() &&
            lane(133,139).getType()==Material.PISTON_HEAD && lane(134,139).getType()==Material.OBSIDIAN,
            "power loss after reload cannot retract unresolved actuator");
        power(132,139,true);
        lane(134,139).setType(Material.STONE,false);
        put(lane(133,140),record("stone"));
        later(30, () -> verifyRepairs(player));
    }

    private void verifyRepairs(Player player) {
        check(journalCount(180,252)==0 && marked(lane(182,252),"stone") && empty(lane(181,252)),
            "repair after abrupt stop settles once");
        check(lane(134,139).getType()==Material.STONE && marked(lane(134,139),"stone") &&
            empty(lane(133,139)) && !journal(139),"destination repair completes journal");
        check(lane(134,140).getType()==Material.STONE && marked(lane(134,140),"stone") &&
            empty(lane(133,140)) && !journal(140),"record repair completes journal");
        dismantleChain(141, "dismantle policy permits same chain", "dismantle policy sticky pull", () -> {
            bypass.setPermission("sharecontrol.bypass.protected-break",false);
            check(!player.hasPermission("sharecontrol.bypass.protected-break"),"dismantle nearby bypass denied");
            dismantleChain(143, "dismantle without bypass permits chain", "dismantle without bypass permits pull",
                this::dismantleTorch);
        });
    }

    private void dismantleChain(int z, String push, String pull, Runnable next) {
        piston(132,z,true); chain(132,z); power(132,z,true);
        later(20, () -> {
            check(lane(134,z).getType()==Material.STONE && marked(lane(134,z),"stone"), push);
            power(132,z,false);
            later(20, () -> {
                check(lane(133,z).getType()==Material.STONE && marked(lane(133,z),"stone"), pull);
                next.run();
            });
        });
    }

    private void dismantleTorch() {
        piston(164,180,true); lane(165,180).setType(Material.STONE,false);
        at(166,199,180).setType(Material.STONE,false); lane(166,180).setType(Material.TORCH,false);
        power(164,180,true);
        piston(164,181,true); lane(165,181).setType(Material.STONE,false);
        at(166,199,181).setType(Material.STONE,false); lane(166,181).setType(Material.TORCH,false);
        mark(lane(165,181)); mark(lane(166,181)); power(164,181,true);
        later(8, () -> {
            check(lane(166,180).getType()==Material.STONE && empty(lane(166,180)) &&
                lane(165,181).getType()==Material.STONE && marked(lane(165,181),"stone") &&
                lane(166,181).getType()==Material.TORCH && marked(lane(166,181),"torch"),
                "dismantle break-only movement and veto preserve expected blocks");
            Location torchArea=new Location(world,166.5,200.5,180.5);
            int live=itemCount(torchArea,4,Material.TORCH), xp=xpCount(torchArea,4);
            check(torchSpawns.getOrDefault(180,0)==1 && torchSpawns.getOrDefault(181,0)==0 &&
                torchXp.getOrDefault(180,0)==0 && torchXp.getOrDefault(181,0)==0 && live==1 && xp==0,
                "dismantle ordinary torch drops once, vetoed torch grants nothing live=" + live +
                " xp=" + xp + " spawned=" + torchSpawns);
            complexLanes(184,() -> specialLanes(220,() -> doBlast(0)));
        });
    }
}
