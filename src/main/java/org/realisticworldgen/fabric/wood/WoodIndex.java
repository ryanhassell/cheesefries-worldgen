package org.realisticworldgen.fabric.wood;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** R303, R307, R401. WHERE THE HOLLOWS AND THE SAP WELLS ARE, chunk by chunk, so an animal can ask for the nearest one
 *  without searching the wood.
 *
 *  The sugar glider's seam says it in as many words: a hollow is asked for "at most once every 200 ticks per glider",
 *  within 24 blocks, and "may be a straight scan of the hollows a chunk already knows about and must not be a world
 *  search". A 24-block cube is forty thousand block reads; a colony of eight asking at once is a third of a million.
 *  So the wood keeps a LIST: every loaded chunk's hollows and wells, found once when the chunk loads and kept current by
 *  the blocks themselves as they are cut, filled, placed and broken.
 *
 *  <h2>Finding them when a chunk loads</h2>
 *  A chunk is asked section by section whether its palette could hold either block at all ({@code maybeHas}), which
 *  for almost every section is a no that costs a palette read; only a section that says yes is walked. The hollows a
 *  wood generates with and the ones cut since the chunk was last loaded are found alike, because both are simply
 *  blocks in the chunk.
 *
 *  <h2>What it is not</h2>
 *  Not saved: it is rebuilt from the blocks every time, so it cannot disagree with them for longer than a chunk is
 *  loaded. Not the truth: a caller always checks the block it is given, because a block can change between a
 *  chunk's load and the next time it is asked about. */
public final class WoodIndex {
    private WoodIndex() {}

    /** Which of the two things a position is. */
    public enum Kind {HOLLOW,WELL}
    private static final Map<ResourceKey<Level>,Long2ObjectOpenHashMap<LongOpenHashSet>> HOLLOWS=new HashMap<>(),WELLS=new HashMap<>();
    /** Tenants a hollow has told the wood about -- a sugar glider colony -- by position, so the next asker can be refused. */
    private static final Map<ResourceKey<Level>,Map<Long,Integer>> TENANTS=new HashMap<>();

    public static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level,chunk,generated)->scan(level,chunk));
        ServerChunkEvents.CHUNK_UNLOAD.register((level,chunk)->forget(level,chunk.getPos()));
        ServerLevelEvents.UNLOAD.register((server,level)->{
            HOLLOWS.remove(level.dimension());WELLS.remove(level.dimension());TENANTS.remove(level.dimension());
        });
    }

    private static Long2ObjectOpenHashMap<LongOpenHashSet> of(Level level,Kind kind) {
        return (kind==Kind.HOLLOW?HOLLOWS:WELLS).computeIfAbsent(level.dimension(),k->new Long2ObjectOpenHashMap<>());
    }
    /** Which kind a block is, or null. */
    static Kind kindOf(BlockState state) {
        if(state.getBlock() instanceof TreeHollowBlock) return Kind.HOLLOW;
        if(state.getBlock() instanceof SapWellBlock) return Kind.WELL;
        return null;
    }

    /** A block of one of the two kinds is there now. Called by the blocks themselves as they are set. */
    public static void placed(Level level,BlockPos pos,Kind kind) {
        if(level.isClientSide()) return;
        of(level,kind).computeIfAbsent(ChunkPos.pack(pos),k->new LongOpenHashSet()).add(pos.asLong());
    }
    /** It is gone. */
    public static void removed(Level level,BlockPos pos,Kind kind) {
        if(level.isClientSide()) return;
        var set=of(level,kind).get(ChunkPos.pack(pos));
        if(set!=null) set.remove(pos.asLong());
        if(kind==Kind.HOLLOW) {var t=TENANTS.get(level.dimension());if(t!=null) t.remove(pos.asLong());}
    }
    private static void scan(ServerLevel level,LevelChunk chunk) {
        var sections=chunk.getSections();
        var base=chunk.getPos();
        for(int i=0;i<sections.length;i++) {
            var section=sections[i];
            if(section==null||section.hasOnlyAir()) continue;
            if(!section.maybeHas(s->kindOf(s)!=null)) continue;
            int y0=SectionPos.sectionToBlockCoord(chunk.getMinSectionY()+i);
            for(int y=0;y<16;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                var kind=kindOf(section.getBlockState(x,y,z));
                if(kind!=null) placed(level,new BlockPos(base.getMinBlockX()+x,y0+y,base.getMinBlockZ()+z),kind);
            }
        }
    }
    private static void forget(ServerLevel level,ChunkPos pos) {
        long key=pos.pack();
        var h=HOLLOWS.get(level.dimension());if(h!=null) h.remove(key);
        var w=WELLS.get(level.dimension());if(w!=null) w.remove(key);
    }

    /** THE NEAREST ONE the caller will have, within a radius, from the list the loaded chunks keep. The chunks in range
     *  are visited and every position in them is measured; the block at the answer is checked by the caller. */
    public static BlockPos nearest(Level level,BlockPos from,int radius,Kind kind,Predicate<BlockPos> wanted) {
        var map=of(level,kind);
        if(map.isEmpty()) return null;
        BlockPos best=null;double closest=(double)radius*radius;
        int c0x=SectionPos.blockToSectionCoord(from.getX()-radius),c1x=SectionPos.blockToSectionCoord(from.getX()+radius);
        int c0z=SectionPos.blockToSectionCoord(from.getZ()-radius),c1z=SectionPos.blockToSectionCoord(from.getZ()+radius);
        for(int cx=c0x;cx<=c1x;cx++) for(int cz=c0z;cz<=c1z;cz++) {
            var set=map.get(ChunkPos.pack(cx,cz));
            if(set==null||set.isEmpty()) continue;
            var it=set.iterator();
            while(it.hasNext()) {
                var pos=BlockPos.of(it.nextLong());
                double d=pos.distSqr(from);
                if(d>closest) continue;
                if(!wanted.test(pos)) continue;
                closest=d;best=pos;
            }
        }
        return best;
    }
    /** How many are listed within a radius, for a report. */
    public static int count(Level level,BlockPos from,int radius,Kind kind) {
        int[] n={0};
        nearest(level,from,radius,kind,p->{n[0]++;return false;});
        return n[0];
    }

    /** R401. A colony has moved into a hollow, or out of it. */
    public static void tenants(Level level,BlockPos hollow,int count) {
        var map=TENANTS.computeIfAbsent(level.dimension(),k->new HashMap<>());
        if(count<=0) map.remove(hollow.asLong()); else map.put(hollow.asLong(),count);
    }
    /** How many animals a hollow has been told it holds. */
    public static int tenants(Level level,BlockPos hollow) {
        var map=TENANTS.get(level.dimension());
        return map==null?0:map.getOrDefault(hollow.asLong(),0);
    }
}
