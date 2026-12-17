package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.Noise;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** DECO-BLOCKS 2.1 (DB-6). {@code rock_lichen}: the dry, unlit crust on the sky-exposed faces of bare stone, in the cold and
 *  temperate stony country (stony and jagged peaks, windswept hills, stony shore, snowy slopes and frozen peaks where the rock
 *  shows, the mod's block fields, stone forests, patterned ground and tepui tops and talus) and on a glacier's foreland.
 *
 *  <ul>
 *   <li><b>Where.</b> A column qualifies when its top block (the {@code WORLD_SURFACE} top) is natural stone
 *       ({@code #base_stone_overworld} or {@code #realistic_worldgen:rocks}) with air over it, so it is sky-exposed by construction.
 *       The TOP face is the air cell over that stone with {@code down}. The STEP faces are, for each of the four neighbours whose
 *       top is lower by 1 to {@value #STEP_MAX}, the air cells beside this column's stone from {@code top - 2} to {@code top}
 *       (at most {@value #STEP_CELLS} a side), each with the face toward the stone. A neighbour across the chunk edge is left to
 *       nobody (a one-block seam), so a chunk lays the same in any order of chunks.</li>
 *   <li><b>How much.</b> A value-noise field at a {@value #PATCH}-block scale: a cell is lichened where {@code field < c},
 *       {@code c = .30 x wet x coldOk x biomeFactor}; {@code wet = .3 + .7 clamp((moisture - .15)/.5)},
 *       {@code coldOk = 1 - clamp((temperature - .75)/.15)} (nothing in a hot desert), the biome factor 1 in the core biomes,
 *       .7 on a glacier foreland and .5 on snowy slopes and frozen peaks.</li>
 *   <li><b>Which tone.</b> Orange (the lichen that feeds on a seabird colony's nitrogen) where the cell is within
 *       {@value #SEA_REACH} blocks of the strand or is a top face higher than {@code sea + } {@value #PERCH}, at a share of 45 %; grey-green
 *       elsewhere (15 % orange). The share is decided by a hash of the {@value #TONE_PATCH}-block cell, so the tones come in patches.</li>
 *   <li><b>Laws.</b> The frame's common laws (air cell, natural stone support, no structure box, nothing on or under snow or ice,
 *       no water beside the cell: rock lichen is no fluid holder), a cap of {@value #CAP} faces a chunk (the thinnest rolls are
 *       kept), and every decision a hash of the seed and the cell.</li>
 *  </ul>
 *
 *  <p>VO-17b lays the lichen on old lava flows with its own age rule through {@link #face}, which keeps these laws. This class
 *  reads no volcano. */
final class LichenDeco {
    private LichenDeco() {}

    static final int CAP=64,STEP_MAX=6,STEP_CELLS=3,SEA_REACH=24,PERCH=60;
    static final double LOGISTIC=3.77;
    static final double PATCH=5.0,TONE_PATCH=7.0,NEAR_ORANGE=.45,INLAND_ORANGE=.15;
    private static final long SALT_FIELD=0x71C4E0F100L,SALT_TONE=0x71C4E0F200L;

    private static ResourceKey<Biome> ours(String path) {return ResourceKey.create(Registries.BIOME,net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path));}

    /** The biomes that carry the lichen, with their factor. */
    private static final Map<ResourceKey<Biome>,Double> BIOME=new HashMap<>();
    static {
        for(var k:List.of(Biomes.STONY_PEAKS,Biomes.JAGGED_PEAKS,Biomes.WINDSWEPT_HILLS,Biomes.WINDSWEPT_GRAVELLY_HILLS,Biomes.STONY_SHORE,
                ours("block_field"),ours("stone_forest"),ours("patterned_ground"),ours("tepui_summit"),ours("tepui_talus"))) BIOME.put(k,1.0);
        BIOME.put(Biomes.SNOWY_SLOPES,.5);
        BIOME.put(Biomes.FROZEN_PEAKS,.5);
    }
    static final double FORELAND=.7;

    /** The stone a lichen crusts: {@code #minecraft:base_stone_overworld} or {@code #realistic_worldgen:rocks}, and natural. */
    static boolean stone(BlockState state) {
        return (state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(RockContent.ROCKS_TAG))&&DecoGround.natural(state);
    }

    private static double clamp(double v) {return Math.max(0,Math.min(1,v));}

    /** {@code .3 + .7 clamp((moisture - .15)/.5)}. */
    static double wet(double moisture) {return .3+.7*clamp((moisture-.15)/.5);}
    /** {@code 1 - clamp((temperature - .75)/.15)}: zero from .9 up. */
    static double coldOk(double temperature) {return 1-clamp((temperature-.75)/.15);}
    /** The chance parameter {@code c} of a cell: the field is compared against it. */
    static double chance(double moisture,double temperature,double biomeFactor) {return .30*wet(moisture)*coldOk(temperature)*biomeFactor;}

    /** The patch field in [0,1] at a cell: 3-D value noise at {@link #PATCH} blocks (sd .45, bell-shaped), put through a logistic that makes it near-uniform, so {@code field < c} covers about {@code c} of the cells (measured: .037 at .05, .23 at .2, .33 at .3). */
    static double field(long seed,int x,int y,int z) {
        double v=Noise.value(seed^SALT_FIELD,x/PATCH,y/PATCH,z/PATCH);
        return 1/(1+Math.exp(-LOGISTIC*v));
    }

    /** The share of orange at a cell: {@link #NEAR_ORANGE} near the sea, or on a TOP face (toward DOWN) higher than {@code sea + } {@value #PERCH};
     *  {@link #INLAND_ORANGE} elsewhere (a step face on high rock keeps the inland share). */
    static double orangeShare(boolean nearSea,Direction toward,int y,int sea) {return nearSea||(toward==Direction.DOWN&&y>sea+PERCH)?NEAR_ORANGE:INLAND_ORANGE;}

    /** The tone of a cell: a hash of its {@link #TONE_PATCH}-block patch against the share. */
    static RockLichenBlock.Tone tone(long seed,int x,int y,int z,Direction toward,boolean nearSea,int sea) {
        double r=DecoDecoration.roll(seed,SALT_TONE,(int)Math.floor(x/TONE_PATCH),0,(int)Math.floor(z/TONE_PATCH));
        return r<orangeShare(nearSea,toward,y,sea)?RockLichenBlock.Tone.ORANGE:RockLichenBlock.Tone.GREY;
    }

    /** The state of a rock-lichen cell carrying the given faces (each the direction from the cell toward its stone). */
    static BlockState state(RockLichenBlock.Tone tone,int faceMask) {
        var s=DecoContent.Deco.ROCK_LICHEN.defaultBlockState().setValue(RockLichenBlock.TONE,tone);
        for(var d:Direction.values()) s=s.setValue(MultifaceBlock.getFaceProperty(d),(faceMask&(1<<d.ordinal()))!=0);
        return s;
    }

    /** VO-17b's hook (and this pass's own single-face write): lays one lichen face in the AIR cell {@code (x,y,z)} on the stone at
     *  {@code cell + toward}. The stone must be {@link #stone}; the frame's laws apply. A cell that already holds rock lichen
     *  keeps its tone and takes the face on top of its others. Returns whether the face is laid (false: it was refused or already there). */
    static boolean face(DecoGround g,int x,int y,int z,Direction toward,RockLichenBlock.Tone tone) {
        int sx=x+toward.getStepX(),sy=y+toward.getStepY(),sz=z+toward.getStepZ();
        if(!g.inside(x,z)||!DecoDecoration.supportOk(g,sx,sy,sz,LichenDeco::stone)) return false;
        var here=g.get(x,y,z);
        if(here.is(DecoContent.Deco.ROCK_LICHEN)) {
            var prop=MultifaceBlock.getFaceProperty(toward);
            if(here.getValue(prop)||g.boxed(x,y,z)||DecoDecoration.snowLike(g.get(x,y+1,z))) return false;
            g.set(x,y,z,here.setValue(prop,true));
            return true;
        }
        return DecoDecoration.lay(g,x,y,z,state(tone,1<<toward.ordinal()),false);
    }

    /** One candidate face: {@code key} is how far under its chance it rolled (the lowest are kept when a chunk is capped). */
    private record Cand(double key,int x,int y,int z,Direction toward,RockLichenBlock.Tone tone) {}
    private static final Comparator<Cand> ORDER=Comparator.comparingDouble(Cand::key).thenComparingInt(Cand::x).thenComparingInt(Cand::z)
            .thenComparingInt(Cand::y).thenComparingInt(c->c.toward.ordinal());

    static void place(DecoGround g,DecoSite site,int minX,int minZ) {
        long seed=site.seed();
        int sea=site.sea();
        var found=new ArrayList<Cand>();
        var nearSea=new HashMap<Long,Boolean>();
        var strand=new Strand(site,minX,minZ);
        int[] tops=new int[256];
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) tops[dz*16+dx]=g.top(minX+dx,minZ+dz);
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz,top=tops[dz*16+dx];
            // The cheap block tests first: the biome and glacier lookups behind the factor ran on every column of the chunk.
            if(top<=g.minY()+2||top>=g.maxY()-3||!stone(g.get(x,top,z))||!g.get(x,top+1,z).isAir()) continue;
            double factor=factor(site,x,z);
            if(factor<=0) continue;
            double c=chance(site.moisture(x,z),site.temperature(x,z),factor);
            if(c<=0) continue;
            // The top face.
            consider(found,g,strand,nearSea,seed,sea,c,x,top+1,z,Direction.DOWN);
            // The step faces: each lower neighbour of this chunk shows its air cells beside this column's stone.
            for(var d:DecoDecoration.HORIZONTAL) {
                int nx=dx+d.getStepX(),nz=dz+d.getStepZ();
                if(nx<0||nx>=16||nz<0||nz>=16) continue;
                int drop=top-tops[nz*16+nx];
                if(drop<1||drop>STEP_MAX) continue;
                int lowest=Math.max(top-2,tops[nz*16+nx]+1);
                for(int y=top;y>=lowest;y--) consider(found,g,strand,nearSea,seed,sea,c,minX+nx,y,minZ+nz,d.getOpposite());
            }
        }
        if(found.isEmpty()) return;
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(CAP);
        var cells=new LinkedHashMap<Long,int[]>();
        var tones=new HashMap<Long,RockLichenBlock.Tone>();
        for(var f:found) {
            if(!budget.take()) break;
            long key=(((long)f.x)&0x3ffffffL)<<38|(((long)f.z)&0x3ffffffL)<<12|(f.y&0xfffL);
            cells.computeIfAbsent(key,k->new int[]{f.x,f.y,f.z,0})[3]|=1<<f.toward.ordinal();
            tones.putIfAbsent(key,f.tone);
        }
        for(var e:cells.entrySet()) {
            var p=e.getValue();
            // Every face was checked for its stone when it was found; the cell laws are checked once for the cell.
            DecoDecoration.lay(g,p[0],p[1],p[2],state(tones.get(e.getKey()),p[3]),false);
        }
    }

    /** The biome factor at a column: 1, .5 or the foreland's .7 (the better of the biome's and the glacier's), 0 where neither carries lichen. */
    private static double factor(DecoSite site,int x,int z) {
        double f=0;
        var biome=site.biome(x,z);
        if(biome!=null) f=BIOME.getOrDefault(biome,0.0);
        if(f<FORELAND&&site.glacier(x,z)==Glaciers.Part.FORELAND) f=FORELAND;
        return f;
    }

    private static void consider(List<Cand> found,DecoGround g,Strand strand,Map<Long,Boolean> nearSea,long seed,int sea,double c,
                                 int x,int y,int z,Direction toward) {
        double field=field(seed,x,y,z);
        if(field>=c) return;
        int sx=x+toward.getStepX(),sy=y+toward.getStepY(),sz=z+toward.getStepZ();
        if(!DecoDecoration.supportOk(g,sx,sy,sz,LichenDeco::stone)) return;
        boolean near=nearSea.computeIfAbsent(((long)(x>>2))<<32^(z>>2)&0xffffffffL,k->nearSea(strand,x,z));
        found.add(new Cand(field/c,x,y,z,toward,tone(seed,x,y,z,toward,near,sea)));
    }

    private static final int[][] RING={{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
    /** Whether the strand is within {@value #SEA_REACH} blocks: the strand, then three rings of eight samples out to the reach. */
    static boolean nearSea(DecoSite site,int x,int z) {
        if(site.strand(x,z)) return true;
        for(int r=8;r<=SEA_REACH;r+=8) for(var o:RING) if(site.strand(x+o[0]*r,z+o[1]*r)) return true;
        return false;
    }
    /** {@link #nearSea} through a per-chunk memo: the same answer at the same cell, each strand column of the chunk's window asked of the model once. */
    static boolean nearSea(Strand strand,int x,int z) {
        if(strand.at(x,z)) return true;
        for(int r=8;r<=SEA_REACH;r+=8) for(var o:RING) if(strand.at(x+o[0]*r,z+o[1]*r)) return true;
        return false;
    }

    /** The seabird strand over the chunk and the {@value #SEA_REACH} blocks round it, read once per column and remembered:
     *  the rings of neighbouring cells overlap, and the model's strand question (a column sample and a shore test) is the
     *  costly part of the pass. */
    static final class Strand {
        private static final int W=16+2*SEA_REACH;
        private final DecoSite site;
        private final int x0,z0;
        private final byte[] known=new byte[W*W];// 0 unknown, 1 no strand, 2 strand
        Strand(DecoSite site,int minX,int minZ) {this.site=site;x0=minX-SEA_REACH;z0=minZ-SEA_REACH;}
        boolean at(int x,int z) {
            int i=(z-z0)*W+(x-x0);
            if(x<x0||z<z0||x-x0>=W||z-z0>=W) return site.strand(x,z);
            byte k=known[i];
            if(k==0) known[i]=k=(byte)(site.strand(x,z)?2:1);
            return k==2;
        }
    }
}
