// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Piston;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.persistence.PersistentDataType;

final class PistonScenarios implements Listener {
    private final MovementFixture fixture;

    PistonScenarios(MovementFixture fixture) {
        this.fixture = fixture;
    }

    private static final boolean PULSE_STRICT = true;
    private NamespacedKey savedJournalKey;
    private byte[] savedJournalBytes;
    private boolean competingPush;
    private Integer cancelledAt;
    private int previousTickEnd;
    private boolean firstMonitorSeen;
    private Restoration firstRestoration;

    private record Restoration(int serverTick, int tickEnd, boolean intact) {}

    @EventHandler(priority=EventPriority.MONITOR)
    public void observeRestoration(ServerTickEndEvent event) {
        if (cancelledAt == null) {
            previousTickEnd = event.getTickNumber();
            return;
        }
        if (firstMonitorSeen) return;
        // Consume the first observation even if a world read throws during dispatch.
        firstMonitorSeen = true;
        int now = Bukkit.getCurrentTick();
        boolean intact = fixture.lane(132,142).getType() == Material.STICKY_PISTON
            && fixture.lane(132,142).getBlockData() instanceof Piston base && base.isExtended()
            && fixture.lane(133,142).getType() == Material.PISTON_HEAD
            && fixture.lane(134,142).getType() == Material.STONE && fixture.marked(fixture.lane(134,142),"stone");
        firstRestoration = new Restoration(now, event.getTickNumber(), intact);
        fixture.plugin.getLogger().info("FIRST MONITOR cancelledAt=" + cancelledAt + " previousEnd=" + previousTickEnd
            + " observation=" + firstRestoration);
    }
    private boolean pendingBlast;
    private boolean pendingBlastSeen;
    private final Map<Integer,Integer> torchSpawns = new HashMap<>();
    private final Map<Integer,Integer> torchXp = new HashMap<>();
    private final Map<Integer,Integer> lateCancels = new HashMap<>();
    private final Map<Integer,Integer> pulses = new HashMap<>();
    private final Map<Integer,Integer> extendsSeen = new HashMap<>();
    private final Map<Integer,Integer> extendCancelled = new HashMap<>();
    private final Map<Integer,Integer> retractsSeen = new HashMap<>();
    private Runnable explosions;

    void start(java.util.function.Consumer<Player> effects, Runnable explosions) {
        this.explosions = explosions;
        first(effects);
    }

    private void first(java.util.function.Consumer<Player> effects) {
        // Require an actual nearby player with the bypass permission in one control.
        if (Bukkit.getOnlinePlayers().isEmpty()) { fixture.later(10,() -> first(effects)); return; }
        var player = fixture.nearby(130);
        effects.accept(player);
        fixture.check(player.hasPermission("sharecontrol.bypass.protected-break"),"nearby bypass granted");
        fixture.piston(132,130,true); fixture.chain(132,130); fixture.power(132,130,true);
        fixture.later(20, () -> {
            fixture.check(extendsSeen.getOrDefault(130,0)>0,"native extend observed");
            fixture.check(fixture.lane(133,130).getType()==Material.PISTON_HEAD &&
                fixture.lane(134,130).getType()==Material.STONE && fixture.lane(135,130).getType()==Material.GLASS &&
                fixture.lane(136,130).getType()==Material.DIRT,"overlapping chain moved");
            fixture.check(fixture.empty(fixture.lane(133,130)) && fixture.marked(fixture.lane(134,130),"stone") &&
                fixture.empty(fixture.lane(135,130)) && fixture.empty(fixture.lane(136,130)),"mark follows source once");
            fixture.power(132,130,false);
            fixture.later(20, () -> {
                fixture.check(retractsSeen.getOrDefault(130,0)>0,"native retract observed");
                fixture.check(fixture.lane(133,130).getType()==Material.STONE &&
                    fixture.lane(134,130).getType()==Material.AIR &&
                    fixture.marked(fixture.lane(133,130),"stone") && fixture.empty(fixture.lane(134,130)),"sticky pull restores mark");
                fixture.check(savedJournalKey!=null && savedJournalBytes!=null && fixture.journalCount(130)==0,
                    "capture actual retract journal after successful settlement");
                fixture.lane(132,130).getChunk().getPersistentDataContainer()
                    .set(savedJournalKey,PersistentDataType.BYTE_ARRAY,savedJournalBytes);
                fixture.setBypass(false);
                fixture.check(!player.hasPermission("sharecontrol.bypass.protected-break"),"nearby bypass denied");
                fixture.piston(132,131,true); fixture.chain(132,131); fixture.power(132,131,true);
                fixture.later(20, () -> {
                    fixture.check(fixture.lane(134,131).getType()==Material.STONE && fixture.marked(fixture.lane(134,131),"stone"),
                        "chain without bypass moved");
                    fixture.power(132,131,false);
                    player.teleport(new Location(fixture.world,1000,220,1000));
                    fixture.later(100,() -> unloadAndFailures(0));
                });
            });
        });
    }
    private void unloadAndFailures(int attempt) {
        fixture.world.setChunkForceLoaded(8,8,false);
        boolean unloaded = fixture.world.unloadChunk(8,8,true);
        if ((!unloaded || fixture.world.isChunkLoaded(8,8)) && attempt<20) {
            fixture.later(20,() -> unloadAndFailures(attempt+1));
            return;
        }
        fixture.check(!fixture.world.isChunkLoaded(8,8),"same chunk saved and unloaded");
        checkUnloadedNeighbor();
        fixture.check(fixture.lane(133,130).getType()==Material.STONE && fixture.marked(fixture.lane(133,130),"stone"),
            "mark survives chunk reload");
        fixture.later(5,this::beginFailures);
    }
    private void checkUnloadedNeighbor() {
        // Only the neighbor beyond the destination (128, 200, 136) is in chunk 8/8.
        var base = fixture.lane(125,136);
        var source = fixture.lane(126,136);
        var target = fixture.lane(127,136);
        var piston = (Piston) Material.PISTON.createBlockData();
        piston.setFacing(BlockFace.EAST);
        base.setBlockData(piston, false);
        source.setType(Material.STONE, false);
        fixture.check(target.isEmpty() && !fixture.world.isChunkLoaded(8,8), "missing neighbor beyond loaded target");
        var denied = new BlockPistonExtendEvent(base, java.util.List.of(source), BlockFace.EAST);
        Bukkit.getPluginManager().callEvent(denied);
        fixture.check(denied.isCancelled() && !fixture.world.isChunkLoaded(8,8) && fixture.journalCount(125,136) == 0,
            "veto leaves unavailable neighbor unloaded");
        fixture.load(133,130);
        var allowed = new BlockPistonExtendEvent(base, java.util.List.of(source), BlockFace.EAST);
        Bukkit.getPluginManager().callEvent(allowed);
        fixture.check(!allowed.isCancelled() && fixture.journalCount(125,136) == 0,
            "ordinary push admitted once neighbor is loaded");
    }

    private void beginFailures() {
        checkReplayAfterReload();
        fixture.nearby(132);
        byte[] unknown = powerRejectedChains();
        powerTorchLanes();
        fixture.later(8, () -> {
            checkRejectedChains(unknown);
            checkTorchOutcomes();
            noPull();
        });
    }

    private void checkReplayAfterReload() {
        fixture.check(fixture.journalCount(130)==0 && fixture.marked(fixture.lane(133,130),"stone") && fixture.empty(fixture.lane(134,130)),
            "already applied batch replays once after chunk reload");
    }

    private byte[] powerRejectedChains() {
        // A later listener cancels the real event after ShareControl has planned it.
        fixture.piston(132,132,true); fixture.chain(132,132); fixture.power(132,132,true);
        fixture.piston(132,133,true); fixture.chain(132,133);
        byte[] unknown = fixture.record("stone"); unknown[7]=30; fixture.put(fixture.lane(133,133),unknown);
        fixture.power(132,133,true);
        fixture.piston(142,134,true); // Crosses x=143 to x=144.
        fixture.lane(143,134).setType(Material.STONE,false); fixture.mark(fixture.lane(143,134)); fixture.power(142,134,true);
        return unknown;
    }

    private void powerTorchLanes() {
        fixture.piston(132,135,true); fixture.lane(133,135).setType(Material.STONE,false);
        fixture.at(134,199,135).setType(Material.STONE,false); fixture.lane(134,135).setType(Material.TORCH,false);
        fixture.power(132,135,true);
        fixture.piston(132,129,true); fixture.lane(133,129).setType(Material.STONE,false);
        fixture.lane(134,129).setType(Material.TORCH,false);
        fixture.mark(fixture.lane(133,129)); fixture.power(132,129,true);
        fixture.piston(132,136,true); fixture.lane(133,136).setType(Material.STONE,false);
        fixture.at(134,199,136).setType(Material.STONE,false); fixture.lane(134,136).setType(Material.TORCH,false);
        fixture.mark(fixture.lane(133,136)); fixture.mark(fixture.lane(134,136)); fixture.power(132,136,true);
    }

    private void checkRejectedChains(byte[] unknown) {
        fixture.check(extendsSeen.getOrDefault(132,0)>0 && fixture.lane(133,132).getType()==Material.STONE &&
            fixture.marked(fixture.lane(133,132),"stone") && fixture.lane(134,132).getType()==Material.GLASS,"cancelled chain intact");
        fixture.check(extendsSeen.getOrDefault(133,0)>0 && fixture.lane(133,133).getType()==Material.STONE &&
            Arrays.equals(fixture.bytes(fixture.lane(133,133)),unknown) && fixture.lane(134,133).getType()==Material.GLASS,
            "unknown record blocks whole chain");
        fixture.check(extendsSeen.getOrDefault(134,0)>0 && fixture.lane(143,134).getType()==Material.STONE &&
            fixture.marked(fixture.lane(143,134),"stone") && fixture.lane(144,134).getType()==Material.AIR && fixture.empty(fixture.lane(144,134)),
            "cross chunk chain rejected intact");
    }

    private void checkTorchOutcomes() {
        fixture.check(fixture.lane(134,135).getType()==Material.STONE && fixture.empty(fixture.lane(134,135)) &&
            fixture.empty(fixture.lane(133,135)),"ordinary break-only torch and unmarked push");
        fixture.check(fixture.lane(133,129).getType()==Material.STONE && fixture.marked(fixture.lane(133,129),"stone") &&
            fixture.lane(134,129).getType()==Material.TORCH && fixture.empty(fixture.lane(134,129)) &&
            torchSpawns.getOrDefault(129,0)==0 && torchXp.getOrDefault(129,0)==0,
            "ordinary torch cannot pay before marked transfer");
        fixture.check(fixture.lane(133,136).getType()==Material.STONE && fixture.marked(fixture.lane(133,136),"stone") &&
            fixture.lane(134,136).getType()==Material.TORCH && fixture.marked(fixture.lane(134,136),"torch"),
            "marked break-only torch blocks chain");
        Location torchArea=new Location(fixture.world,134.5,200.5,135.5);
        int live=fixture.itemCount(torchArea,4,Material.TORCH), xp=fixture.xpCount(torchArea,4);
        fixture.check(torchSpawns.getOrDefault(135,0)==1 && torchSpawns.getOrDefault(136,0)==0 &&
            torchXp.getOrDefault(135,0)==0 && torchXp.getOrDefault(136,0)==0 && live==1 && xp==0,
            "ordinary break-only torch drops once and vetoed torch adds no items or XP live=" + live +
            " xp=" + xp + " spawned=" + torchSpawns);
    }

    private void noPull() {
        fixture.piston(132,137,true); fixture.power(132,137,true);
        fixture.piston(132,138,true); fixture.power(132,138,true);
        fixture.later(12, () -> {
            fixture.lane(134,137).setType(Material.OBSIDIAN,false);
            fixture.lane(134,138).setType(Material.OBSIDIAN,false);
            fixture.mark(fixture.lane(133,137)); // Deliberately stale head record protects the head.
            fixture.power(132,137,false); fixture.power(132,138,false);
            fixture.later(20, () -> {
                fixture.check(fixture.lane(132,137).getType()==Material.STICKY_PISTON &&
                    ((Piston)fixture.lane(132,137).getBlockData()).isExtended() &&
                    fixture.lane(133,137).getType()==Material.PISTON_HEAD && fixture.marked(fixture.lane(133,137),"piston_head"),
                    "no-pull marked head remains protected");
                fixture.check(fixture.lane(132,138).getType()==Material.STICKY_PISTON &&
                    !((Piston)fixture.lane(132,138).getBlockData()).isExtended() && fixture.lane(133,138).getType()==Material.AIR,
                    "no-pull ordinary control retracts");
                cancelledPull();
            });
        });
    }
    private void cancelledPull() {
        fixture.piston(132,142,true); fixture.chain(132,142); fixture.power(132,142,true);
        fixture.later(20, () -> {
            fixture.check(fixture.lane(134,142).getType()==Material.STONE && fixture.marked(fixture.lane(134,142),"stone"),
                "sticky cancellation precondition");
            var sideways=(Directional)Material.PISTON.createBlockData();
            sideways.setFacing(BlockFace.SOUTH);
            fixture.lane(133,140).setBlockData(sideways,false);
            fixture.lane(133,141).setType(Material.GLASS,false);
            fixture.power(132,142,false);
            fixture.later(20, () -> {
                fixture.check(firstRestoration != null && firstRestoration.serverTick() == cancelledAt
                    && firstRestoration.tickEnd() == previousTickEnd + 1 && firstRestoration.intact(),
                    "cancelled pull restored at first MONITOR without placement");
                fixture.check(retractsSeen.getOrDefault(142,0)>0 &&
                    fixture.lane(132,142).getType()==Material.STICKY_PISTON &&
                    ((Piston)fixture.lane(132,142).getBlockData()).isExtended() &&
                    fixture.lane(133,142).getType()==Material.PISTON_HEAD &&
                    fixture.lane(134,142).getType()==Material.STONE && fixture.marked(fixture.lane(134,142),"stone"),
                    "cancelled sticky pull preserves base, head, payload and mark");
                fixture.check(competingPush && fixture.lane(133,141).getType()==Material.GLASS &&
                    fixture.lane(133,140).getType()==Material.PISTON && !((Piston)fixture.lane(133,140).getBlockData()).isExtended(),
                    "same-tick competing push cannot occupy cancelled head seen="+competingPush+" base="+fixture.lane(133,140).getBlockData()+" payload="+fixture.lane(133,141).getType());
                fixture.power(133,140,false);
                fixture.lane(133,140).setType(Material.AIR,false);
                fixture.lane(133,141).setType(Material.AIR,false);
                complexLanes(182,() -> specialLanes(190,this::faults));
            });
        });
    }
    private void complexLanes(int z, Runnable next) {
        fixture.piston(164,z,true);
        fixture.lane(165,z).setType(Material.STONE,false);
        fixture.lane(166,z).setType(Material.STONE,false);
        fixture.lane(167,z).setType(Material.GLASS,false);
        byte[] first=fixture.revisedRecord("stone",11,101), second=fixture.revisedRecord("stone",22,202);
        fixture.put(fixture.lane(165,z),first); fixture.put(fixture.lane(166,z),second);
        fixture.power(164,z,true);
        int fenceZ=z+12;
        fixture.piston(164,fenceZ,true);
        fixture.lane(165,fenceZ).setType(Material.STONE,false);
        var fence=(Waterlogged)Material.OAK_FENCE.createBlockData();
        fence.setWaterlogged(true);
        fixture.lane(166,fenceZ).setBlockData(fence,false);
        String fenceData=fixture.lane(166,fenceZ).getBlockData().getAsString();
        fixture.mark(fixture.lane(165,fenceZ)); fixture.power(164,fenceZ,true);
        fixture.later(10, () -> {
            fixture.check(fixture.lane(166,z).getType()==Material.STONE && Arrays.equals(fixture.bytes(fixture.lane(166,z)),first) &&
                fixture.lane(167,z).getType()==Material.STONE && Arrays.equals(fixture.bytes(fixture.lane(167,z)),second) &&
                fixture.lane(168,z).getType()==Material.GLASS && fixture.empty(fixture.lane(165,z)) && fixture.empty(fixture.lane(168,z)),
                "overlap preserves distinct builders and revisions");
            String fenceActual=fixture.lane(166,fenceZ).getBlockData().getAsString();
            fixture.check(extendsSeen.getOrDefault(fenceZ,0)>0 && fixture.lane(165,fenceZ).getType()==Material.STONE &&
                fixture.marked(fixture.lane(165,fenceZ),"stone") && fenceActual.equals(fenceData) &&
                fixture.lane(167,fenceZ).getType()==Material.AIR && fixture.empty(fixture.lane(167,fenceZ)) && fixture.journalCount(164,fenceZ)==0,
                "waterlogged fence veto preserves whole chain expected=" + fenceData + " actual=" + fenceActual +
                " source=" + fixture.lane(165,fenceZ).getBlockData().getAsString() +
                " dest=" + fixture.lane(167,fenceZ).getBlockData().getAsString() +
                " events=" + extendsSeen.getOrDefault(fenceZ,0) +
                " cancelled=" + extendCancelled.getOrDefault(fenceZ,0));
            fixture.power(164,z,false);
            fixture.later(10, () -> {
                fixture.check(fixture.lane(165,z).getType()==Material.STONE && Arrays.equals(fixture.bytes(fixture.lane(165,z)),first) &&
                    Arrays.equals(fixture.bytes(fixture.lane(167,z)),second) && fixture.empty(fixture.lane(166,z)),
                    "overlap sticky pull preserves other attribution");
                bedBreak(z+4,next);
            });
        });
    }
    private void bedBreak(int z, Runnable next) {
        fixture.piston(164,z,true);
        fixture.lane(165,z).setType(Material.STONE,false);
        fixture.mark(fixture.lane(165,z));
        fixture.bedPair(166,200,z);
        String foot=fixture.lane(166,z).getBlockData().getAsString();
        String head=fixture.lane(166,z+1).getBlockData().getAsString();
        fixture.power(164,z,true);
        fixture.later(8, () -> {
            byte[] bed=fixture.revisedRecord("white_bed",33,303);
            fixture.check(extendsSeen.getOrDefault(z,0)>0 && fixture.lane(165,z).getType()==Material.STONE &&
                fixture.marked(fixture.lane(165,z),"stone") && fixture.lane(166,z).getBlockData().getAsString().equals(foot) &&
                fixture.lane(166,z+1).getBlockData().getAsString().equals(head) &&
                Arrays.equals(fixture.bytes(fixture.lane(166,z)),bed) && Arrays.equals(fixture.bytes(fixture.lane(166,z+1)),bed) &&
                fixture.lane(167,z).getType()==Material.AIR && fixture.journalCount(164,z)==0,
                "marked chain and break-only bed veto preserves both halves");
            next.run();
        });
    }
    private void specialLanes(int z, Runnable next) {
        byte[] mark=fixture.revisedRecord("stone",44,404);
        fixture.piston(164,z,true);
        fixture.lane(165,z).setType(Material.STONE,false); fixture.put(fixture.lane(165,z),mark);
        fixture.power(164,z,true);
        fixture.piston(164,z+2,false);
        fixture.lane(165,z+2).setType(Material.STONE,false); fixture.put(fixture.lane(165,z+2),mark);
        fixture.power(164,z+2,true);
        fixture.later(30, () -> {
            pulseResult(z,mark,true);
            pulseResult(z+2,mark,false);
            int cancelled=z+1;
            fixture.piston(164,z+9,false);
            fixture.power(164,z+9,true);
            fixture.piston(164,cancelled,true);
            fixture.lane(165,cancelled).setType(Material.STONE,false); fixture.put(fixture.lane(165,cancelled),mark);
            fixture.power(164,cancelled,true);
            fixture.later(15, () -> {
                fixture.check(fixture.lane(166,cancelled).getType()==Material.STONE &&
                    Arrays.equals(fixture.bytes(fixture.lane(166,cancelled)),mark),"late-cancel pull precondition");
                fixture.check(fixture.lane(165,z+9).getType()==Material.PISTON_HEAD,"mature normal head before cancellation");
                fixture.power(164,z+9,false);
                fixture.power(164,cancelled,false);
                fixture.later(20, () -> {
                    fixture.check(retractsSeen.getOrDefault(z+9,0)>0 && fixture.lane(165,z+9).getType()==Material.AIR,
                        "HIGHEST edit of mature normal head survives cancellation");
                    fixture.check(lateCancels.getOrDefault(cancelled,0)>0 &&
                        fixture.lane(164,cancelled).getType()==Material.STICKY_PISTON &&
                        ((Piston)fixture.lane(164,cancelled).getBlockData()).isExtended() &&
                        fixture.lane(165,cancelled).getType()==Material.PISTON_HEAD &&
                        fixture.lane(166,cancelled).getType()==Material.STONE &&
                        Arrays.equals(fixture.bytes(fixture.lane(166,cancelled)),mark) && fixture.empty(fixture.lane(165,cancelled)) &&
                        fixture.journalCount(164,cancelled)==0,
                        "late MONITOR cancellation preserves extended base, head, mark and clears journal");
                    next.run();
                });
            });
        });
    }
    private void pulseResult(int z, byte[] mark, boolean sticky) {
        Block base=fixture.lane(164,z), a=fixture.lane(165,z), b=fixture.lane(166,z);
        boolean retracted=base.getBlockData() instanceof Piston p && !p.isExtended() &&
            base.getType()==(sticky ? Material.STICKY_PISTON : Material.PISTON);
        boolean first=a.getType()==Material.STONE && b.getType()==Material.AIR &&
            Arrays.equals(fixture.bytes(a),mark) && fixture.empty(b);
        boolean second=a.getType()==Material.AIR && b.getType()==Material.STONE &&
            fixture.empty(a) && Arrays.equals(fixture.bytes(b),mark);
        long journals=fixture.journalCount(164,z);
        boolean ok=pulses.getOrDefault(z,0)>0 && retracted && (first || second) && journals==0;
        String result="rapid pulse sticky=" + sticky + " base=" + base.getBlockData().getAsString() +
            " source=" + a.getBlockData().getAsString() + " destination=" + b.getBlockData().getAsString() +
            " sourceMark=" + !fixture.empty(a) + " destinationMark=" + !fixture.empty(b) + " journals=" + journals;
        fixture.plugin.getLogger().info("PULSE " + result);
        if (PULSE_STRICT || ok) fixture.check(ok,result);
        else fixture.plugin.getLogger().warning("PULSE OBSERVATION " + result);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void pulse(BlockPistonExtendEvent e) {
        int z=e.getBlock().getZ();
        if (e.getBlock().getX()!=164 || e.getBlock().getY()!=200 ||
            (z!=190 && z!=192 && z!=220 && z!=222) || e.isCancelled()) return;
        if (pulses.putIfAbsent(z,1)==null) fixture.later(1,() -> fixture.power(164,z,false));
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
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void entitySpawn(EntitySpawnEvent e) {
        if (!(e.getEntity() instanceof ExperienceOrb orb)) return;
        Location l=e.getEntity().getLocation();
        if (l.getBlockY()>=198 && l.getBlockY()<=202) {
            torchXp.merge(l.getBlockZ(),orb.getExperience(),Integer::sum);
        }
    }
    private void faults() {
        fixture.piston(132,139,true); fixture.chain(132,139);
        fixture.piston(132,140,true); fixture.chain(132,140);
        fixture.power(132,139,true); fixture.power(132,140,true);
        fixture.later(25, () -> {
            fixture.check(fixture.journalCount(139)==2,"both incomplete intents remain in chunk");
            fixture.check(fixture.lane(134,139).getType()==Material.OBSIDIAN && fixture.journal(139),
                "partial world outcome retains journal");
            fixture.check(fixture.bytes(fixture.lane(133,140))!=null && fixture.bytes(fixture.lane(133,140))[7]==30 && fixture.journal(140),
                "unknown mark retains journal and original bytes");
            pendingBlast=true;
            fixture.world.createExplosion(new Location(fixture.world,136.5,200.5,139.5),3,false,true);
            pendingBlast=false;
            fixture.check(pendingBlastSeen && fixture.lane(135,139).getType()==Material.GLASS &&
                fixture.journalCount(139)==2,"pending journal protects its affected blocks from blast");
            explosions.run();
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void extend(BlockPistonExtendEvent e) {
        int z=e.getBlock().getZ();
        if (e.getBlock().getY()!=200) return;
        if(e.getBlock().getX()==133 && z==140 && fixture.lane(133,142).getType().isAir()) {
            competingPush=true;
            fixture.plugin.getLogger().info("COMPETING tick=" + Bukkit.getCurrentTick() + " cancel="+e.isCancelled());
        }
        extendsSeen.merge(z,1,Integer::sum);
        if (z==132) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void fault(BlockPistonExtendEvent e) {
        int z=e.getBlock().getZ();
        if (e.getBlock().getY()==200 && e.isCancelled()) extendCancelled.merge(z,1,Integer::sum);
        if (e.isCancelled() || e.getBlock().getY()!=200 || (z!=139 && z!=140)) return;
        fixture.later(1, () -> {
            if (z==139) fixture.lane(134,z).setType(Material.OBSIDIAN,false);
            else { byte[] unknown=fixture.record("stone"); unknown[7]=30; fixture.put(fixture.lane(133,z),unknown); }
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
                fixture.lane(165,e.getBlock().getZ()).setType(Material.AIR,false);
            }
            if (e.getBlock().equals(fixture.lane(132,142))) {
                e.setCancelled(true);
                if (cancelledAt != null) return;
                cancelledAt = Bukkit.getCurrentTick();
                fixture.plugin.getLogger().info("CANCEL competing target " + fixture.lane(133,142).getType() + " tick=" + cancelledAt);
                fixture.power(133,140,true);
            }
        }
    }

    @EventHandler(priority=EventPriority.LOWEST) public void pendingExplosion(BlockExplodeEvent e) {
        if (pendingBlast && e.blockList().contains(fixture.lane(135,139))) pendingBlastSeen=true;
    }

    void dismantle(Player player, Runnable explosions) {
        this.explosions = explosions;
        dismantleChain(141, "dismantle policy permits same chain", "dismantle policy sticky pull", () -> {
            fixture.setBypass(false);
            fixture.check(!player.hasPermission("sharecontrol.bypass.protected-break"),"dismantle nearby bypass denied");
            dismantleChain(143, "dismantle without bypass permits chain", "dismantle without bypass permits pull",
                this::dismantleTorch);
        });
    }

    private void dismantleChain(int z, String push, String pull, Runnable next) {
        fixture.piston(132,z,true); fixture.chain(132,z); fixture.power(132,z,true);
        fixture.later(20, () -> {
            fixture.check(fixture.lane(134,z).getType()==Material.STONE && fixture.marked(fixture.lane(134,z),"stone"), push);
            fixture.power(132,z,false);
            fixture.later(20, () -> {
                fixture.check(fixture.lane(133,z).getType()==Material.STONE && fixture.marked(fixture.lane(133,z),"stone"), pull);
                next.run();
            });
        });
    }

    private void dismantleTorch() {
        fixture.piston(164,180,true); fixture.lane(165,180).setType(Material.STONE,false);
        fixture.at(166,199,180).setType(Material.STONE,false); fixture.lane(166,180).setType(Material.TORCH,false);
        fixture.power(164,180,true);
        fixture.piston(164,181,true); fixture.lane(165,181).setType(Material.STONE,false);
        fixture.at(166,199,181).setType(Material.STONE,false); fixture.lane(166,181).setType(Material.TORCH,false);
        fixture.mark(fixture.lane(165,181)); fixture.mark(fixture.lane(166,181)); fixture.power(164,181,true);
        fixture.later(8, () -> {
            fixture.check(fixture.lane(166,180).getType()==Material.STONE && fixture.empty(fixture.lane(166,180)) &&
                fixture.lane(165,181).getType()==Material.STONE && fixture.marked(fixture.lane(165,181),"stone") &&
                fixture.lane(166,181).getType()==Material.TORCH && fixture.marked(fixture.lane(166,181),"torch"),
                "dismantle break-only movement and veto preserve expected blocks");
            Location torchArea=new Location(fixture.world,166.5,200.5,180.5);
            int live=fixture.itemCount(torchArea,4,Material.TORCH), xp=fixture.xpCount(torchArea,4);
            fixture.check(torchSpawns.getOrDefault(180,0)==1 && torchSpawns.getOrDefault(181,0)==0 &&
                torchXp.getOrDefault(180,0)==0 && torchXp.getOrDefault(181,0)==0 && live==1 && xp==0,
                "dismantle ordinary torch drops once, vetoed torch grants nothing live=" + live +
                " xp=" + xp + " spawned=" + torchSpawns);
            complexLanes(184,() -> specialLanes(220,explosions));
        });
    }
}
