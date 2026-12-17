package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.Icicles;
import org.realisticworldgen.planet.PlanetModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntBinaryOperator;

/** Icicles in the cold country ({@link Icicles}): hung in the real chunk, under whatever real ceilings it ended up with.
 *
 *  It runs after every feature, because a ceiling is whatever the density, the carvers, the glacier, the frozen falls
 *  and every feature left with air under it -- an overhang on a crag, the lip of a cliff, the roof of a cave near the
 *  surface, the ice over a glacier's snout cave, the ice of a frozen fall's lip -- and none of those is known anywhere
 *  but in the blocks. So it reads each column down from its top block for {@link Icicles#REACH} blocks, and wherever a
 *  block an icicle can freeze onto has air under it, asks the rule how long an icicle hangs there, from the cold at that
 *  height, the water that reaches it through what stands over it, whether it is a drip edge, and the room under it.
 *
 *  What it hangs is 26.3's speleothem in {@link IcicleBlock}, each segment already the thickness the block itself would
 *  settle to ({@link IcicleBlock#thickness}), so the first update changes nothing. It never floats: every segment is
 *  laid under the ceiling or the segment it hangs from, in the same column, and nothing is laid anywhere else.
 *
 *  A chunk no cold reaches costs five temperature reads. Every write is inside the chunk's own sixteen columns; the
 *  only reads outside it are the four blocks beside a ceiling at its own level, one block into the neighbour, which the
 *  feature pass may read, and every decision is a hash of the block's position, so a chunk hangs the same icicles
 *  whatever was generated first. */
final class IcicleDecoration {
    private IcicleDecoration() {}

    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** What a block is to an icicle: ice, rock or soil it can freeze onto, or null where it cannot hang (not solid
     *  underneath, a plant, wood, snow, anything built). */
    @FunctionalInterface interface Hosts {Icicles.Host of(BlockState state,int x,int y,int z);}
    /** The temperature on the model's climate scale at a block. */
    @FunctionalInterface interface Climate {double at(int x,int y,int z);}
    /** What was hung, for a test or a report. */
    record Placed(int icicles,int segments,int[] byLength,int[] byHost) {}

    /** WHAT THIS RUN HAS HUNG: chunks cold enough to look in, icicles and segments, by host and by length. */
    static final AtomicLong CHUNKS=new AtomicLong(),ICICLES=new AtomicLong(),SEGMENTS=new AtomicLong();
    static final AtomicLong[] BY_HOST={new AtomicLong(),new AtomicLong(),new AtomicLong()},
            BY_LENGTH={new AtomicLong(),new AtomicLong(),new AtomicLong(),new AtomicLong(),new AtomicLong()};
    static String tally() {
        var hosts=new StringBuilder();
        for(var h:Icicles.Host.values()) hosts.append(h.name().toLowerCase(Locale.ROOT)).append(' ').append(BY_HOST[h.ordinal()].get()).append(' ');
        var lengths=new StringBuilder();
        for(int l=1;l<=Icicles.LONGEST;l++) lengths.append(l).append(':').append(BY_LENGTH[l].get()).append(' ');
        return String.format(Locale.ROOT,"%d cold chunks looked in; %d icicles in %d segments; by host %s; by length %s",
                CHUNKS.get(),ICICLES.get(),SEGMENTS.get(),hosts.toString().trim(),lengths.toString().trim());
    }

    /** The game's hook, from {@code applyBiomeDecoration}. */
    static Placed place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        // THE GATE: the cold at the four corners and the middle, each read sixteen blocks over its own top, which is
        // colder than any ceiling in the chunk is likely to be. Nowhere cold, nothing to do.
        boolean cold=false;
        for(int[] c:new int[][]{{8,8},{0,0},{15,0},{0,15},{15,15}}) {
            int top=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,c[0],c[1]);
            if(Icicles.cold(Glaciers.temperature(model,minX+c[0]+.5,minZ+c[1]+.5,top+16))>0) {cold=true;break;}
        }
        if(!cold) return new Placed(0,0,new int[Icicles.LONGEST+1],new int[3]);
        var pos=new BlockPos.MutableBlockPos();
        Store store=new Store() {
            @Override public BlockState get(int x,int y,int z) {
                pos.set(x,y,z);
                return x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16?chunk.getBlockState(pos):level.getBlockState(pos);
            }
            @Override public void set(int x,int y,int z,BlockState state) {level.setBlock(pos.set(x,y,z),state,2);}
        };
        var probe=new BlockPos.MutableBlockPos();
        // A glacier's snow is firn, and where it bridges a crevasse its lid is ice enough to hang from and its own
        // meltwater: the one snow an icicle is let freeze onto, found by asking the glacier (read, never changed).
        var glaciers=Glaciers.of(model);boolean glacial=glaciers.touches(minX,minZ);
        Hosts hosts=(state,x,y,z)->{
            boolean sturdy=state.isFaceSturdy(level,probe.set(x,y,z),Direction.DOWN);
            if(glacial&&sturdy&&state.is(Blocks.SNOW_BLOCK)) {
                var at=glaciers.at(x,z);
                return at!=null&&at.part()==Glaciers.Part.ICE&&at.bridged()?Icicles.Host.ICE:null;
            }
            return host(state,sturdy);
        };
        var placed=hang(model.seed,minX,minZ,chunk.getMinY(),
                (x,z)->Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x-minX,z-minZ),
                (x,y,z)->Glaciers.temperature(model,x+.5,z+.5,y),hosts,store);
        long looked=CHUNKS.incrementAndGet();
        ICICLES.addAndGet(placed.icicles());SEGMENTS.addAndGet(placed.segments());
        for(int h=0;h<3;h++) BY_HOST[h].addAndGet(placed.byHost()[h]);
        for(int l=1;l<=Icicles.LONGEST;l++) BY_LENGTH[l].addAndGet(placed.byLength()[l]);
        if(looked>=256&&Long.bitCount(looked)==1) RealisticWorldgen.LOGGER.info("Icicles so far: {}",tally());
        return placed;
    }

    /** What an icicle can freeze onto, by tag: the ice family, the overworld's rocks (the mod's own among them) and its
     *  ores, and its soils -- never snow (an igloo is snow, and a cornice is no hold; a glacier's firn bridge is let in by
     *  {@link #place} alone), never wood, leaves, plants, falling sand or gravel, obsidian (in the overworld a ruined
     *  portal's), or anything a structure is built of. It must be a sturdy face underneath. */
    static Icicles.Host host(BlockState state,boolean sturdyUnderneath) {
        if(!sturdyUnderneath) return null;
        if(state.is(BlockTags.ICE)||state.is(WorldgenContent.DIRTY_ICE)) return Icicles.Host.ICE;
        if(state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(BlockTags.TERRACOTTA)||state.is(Blocks.CALCITE)
                ||state.is(Blocks.SANDSTONE)||state.is(Blocks.RED_SANDSTONE)||state.is(Blocks.BASALT)||state.is(Blocks.SMOOTH_BASALT)
                ||state.is(BlockTags.ORES)) return Icicles.Host.ROCK;
        if(state.is(BlockTags.DIRT)||state.is(Blocks.CLAY)||state.is(Blocks.PACKED_MUD)||state.is(WorldgenContent.FROZEN_PEAT)) return Icicles.Host.SOIL;
        return null;
    }

    /** Hangs the icicles of the sixteen columns at (minX, minZ) over any store; the game and the tests both run this.
     *  {@code top} is each column's highest block. */
    static Placed hang(long seed,int minX,int minZ,int minY,IntBinaryOperator top,Climate climate,Hosts hosts,Store store) {
        int icicles=0,segments=0;int[] byLength=new int[Icicles.LONGEST+1],byHost=new int[3];
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            int high=top.applyAsInt(x,z);
            int floor=Math.max(minY+2,high-Icicles.REACH);
            var here=store.get(x,high,z);
            for(int y=high;y>floor;y--) {
                var below=store.get(x,y-1,z);
                if(!below.isAir()||here.isAir()) {here=below;continue;}
                var host=hosts.of(here,x,y,z);
                if(host==null) {here=below;continue;}
                int room=1;
                while(room<=Icicles.LONGEST&&y-1-room>minY&&store.get(x,y-1-room,z).isAir()) room++;
                boolean edge=store.get(x+1,y,z).isAir()||store.get(x-1,y,z).isAir()||store.get(x,y,z+1).isAir()||store.get(x,y,z-1).isAir();
                // The cold at the surface over the ceiling: a cave's roof keeps the winter of the ground over it, not the
                // free air's at its own depth, which the lapse rate would make warmer the deeper it lies.
                int length=Icicles.length(seed,x,y,z,climate.at(x,high,z),host,high-y,edge,room);
                if(length>0) {
                    for(int i=0;i<length;i++)
                        store.set(x,y-1-i,z,WorldgenContent.ICICLE.segment(Direction.DOWN,IcicleBlock.thickness(i,length)));
                    icicles++;segments+=length;byLength[length]++;byHost[host.ordinal()]++;
                    // On past the point: the air under it may open onto another ceiling further down.
                    y-=length;
                    here=store.get(x,y-1,z);
                    continue;
                }
                here=below;
            }
        }
        return new Placed(icicles,segments,byLength,byHost);
    }

    // ---- The smoke's site: the nearest crag in a frozen climate, where the icicles no locate kind names hang. ----
    /** A coarse cell a crag stands in, cold enough at its own ground for icicles to hang under its lips at their fullest,
     *  with the relief of real rock walls. */
    static boolean cliffCell(PlanetModel m,int cell) {
        return m.height(cell)>m.config.seaLevel()+4&&m.relief(cell)>=CLIFF_RELIEF
                &&Icicles.cold(Glaciers.temperature(m,cell))>=.99;
    }
    /** A glacier's snout cave an icicle hangs in: cold at its roof (the cold at least half its full) and dry -- no lake
     *  or sea stands in its portal over its floor, as it does where a snout ends in its own meltwater lake. Probed a tongue
     *  at a time, nearest head first, as the locator probes its snouts: laying out every tongue up front does not fit the
     *  smoke's search budget on MEDIUM. */
    static List<PlanetSites.Site> snoutProbe(PlanetModel m,Glaciers.Tongue t) {
        var l=Glaciers.of(m).layout(t);
        if(!l.valid||l.cave==null) return List.of();
        var c=l.cave;
        double temperature=Glaciers.temperature(m,c.x(),c.z(),c.floor()+c.height());
        if(Icicles.cold(temperature)<.5) return List.of();
        for(double s=-c.out();s<=c.length();s+=2) {
            var col=m.column((int)Math.floor(c.x()+c.dirX()*s),(int)Math.floor(c.z()+c.dirZ()*s));
            if(Double.isFinite(col.water())&&col.water()>c.floor()+1) return List.of();
        }
        return List.of(new PlanetSites.Site((int)Math.floor(c.x()),c.floor()+1,(int)Math.floor(c.z()),
                String.format(Locale.ROOT,"the snout cave of tongue %d, %.0f m in, its roof at %.2f on the climate scale",
                        t.id(),c.length(),temperature)));
    }
    /** The relief (metres) of a cell whose walls are crags. */
    static final double CLIFF_RELIEF=40;
    /** The steepest column of such a cell, read on a four-block lattice: the largest drop to a neighbour four blocks off. */
    static List<PlanetSites.Site> cliffSite(PlanetModel m,int cell) {
        double[] c=PlanetSites.cellCentre(m,cell);int half=(int)Math.ceil(m.config.cellWidth()/2);
        int bestX=0,bestZ=0;double best=-1;
        for(int dz=-half;dz<=half;dz+=4) for(int dx=-half;dx<=half;dx+=4) {
            int x=(int)Math.floor(c[0])+dx,z=(int)Math.floor(c[1])+dz;
            var s=m.column(x,z);
            if(Double.isFinite(s.water())||s.height()<=m.config.seaLevel()+2) continue;
            if(Icicles.cold(Glaciers.temperature(m,x+.5,z+.5,s.height()))<.99) continue;
            double drop=0;
            for(int[] d:new int[][]{{4,0},{-4,0},{0,4},{0,-4}}) drop=Math.max(drop,s.height()-m.column(x+d[0],z+d[1]).height());
            if(drop>best) {best=drop;bestX=x;bestZ=z;}
        }
        if(best<6) return List.of();
        var out=new ArrayList<PlanetSites.Site>();
        out.add(PlanetSites.surface(m,new double[]{bestX+.5,bestZ+.5},String.format(Locale.ROOT,"a %.0f m drop in four blocks, %.2f on the climate scale",
                best,Glaciers.temperature(m,bestX+.5,bestZ+.5,m.column(bestX,bestZ).height()))));
        return out;
    }
}
