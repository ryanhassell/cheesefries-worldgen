package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.Noise;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** DECO-BLOCKS 2.7, 2.2 and 2.8 (DB-4): the three things a sea shore carries that nothing laid before. In this order, and the
 *  order is the rule (first writer of a cell wins): {@code sea_shells} on the sand of the strand, {@code beach_wrack} along the
 *  swash limit, {@code mussel_bed} in the rock of the intertidal band.
 *
 *  <ul>
 *   <li><b>Shells</b> ({@link SeaShellsBlock}, a block that already exists and only otters and walruses dropped): a
 *       {@code strand} column whose OCEAN-FLOOR block is sand and lies from {@code sea - 2} to {@code sea + 2}. On dry sand the
 *       shells stand in the air cell above; in the swash they are the water source above the sand, waterlogged (a source stays
 *       a source). Density {@code .03 x (.5 + .5 clamp(productivity/.6)) x (1.5 on coral sand or above temperature .7)}, in a
 *       6-block drift field (open 35 %), 1 to 4 shells weighted 60/25/10/5. Cap {@value #SHELL_CAP}.</li>
 *   <li><b>Wrack</b> ({@code beach_wrack}, vanilla's own leaf-litter class): a dry sand or gravel top at {@code sea} or
 *       {@code sea + 1} (so the litter lies in the air cell at {@code sea + 1} or {@code sea + 2}) in a strand column or a
 *       shore biome, with sea water in a column within {@value #SEA_NEAR} blocks: the line is AT the sea, never up the dune.
 *       Density {@code .22 x cold x prod x kelp x line}, {@code cold} 1 below temperature .55 and .35 from .8 up,
 *       {@code kelp} 1.6 beside a kelp forest, {@code line} a 12-block value-noise gate (open 55 %) so the strand is broken
 *       lengths of line. 1 to 4 segments weighted 40/30/20/10. Cap {@value #WRACK_CAP}. A column that is under water is never
 *       dry sand with air above it, which is what {@code GroundCover.sedimented}'s "under water" half asked.</li>
 *   <li><b>Mussel bed</b> ({@code mussel_bed}, a full block): a plain stone block from {@code sea - 2} to {@code sea} in a
 *       {@code stony_shore} column or a strand column with a stone top, with SEA water face-adjacent (a column of the sea,
 *       not a river's: no {@code riverWater}), below temperature .6 and from productivity .3. Solid replaces solid, so no
 *       water moves. In a 6-block patch field (open 30 %), the lowest field values first when more than the cap qualify.
 *       Cap {@value #MUSSEL_CAP}.</li>
 *  </ul>
 *
 *  <p>Every number is a pure function of the seed, the position and the model, and every candidate list is sorted before the cap
 *  is applied, so a chunk lays the same blocks in any order of chunks. Reads are this chunk's blocks, plus the FLUID of cells
 *  up to {@value #SEA_NEAR} blocks beyond its edge ({@link DecoGround#fluid}: the terrain's, which no pass here changes). */
final class ShoreDeco {
    private ShoreDeco() {}

    static final int SHELL_CAP=8,WRACK_CAP=40,MUSSEL_CAP=40,SEA_NEAR=4;
    private static final long SALT_SHELL=0x5EA5E11000L,SALT_SHELL_COUNT=0x5EA5E11100L,SALT_SHELL_FIELD=0x5EA5E11200L,SALT_SHELL_FACE=0x5EA5E11300L,
            SALT_WRACK=0xB3AC4A0000L,SALT_WRACK_SEG=0xB3AC4A0100L,SALT_WRACK_FACE=0xB3AC4A0200L,SALT_WRACK_LINE=0xB3AC4A0300L,
            SALT_MUSSEL=0x3055E10000L;
    private static final int[] SHELL_WEIGHTS={60,25,10,5},WRACK_WEIGHTS={40,30,20,10};

    private static double clamp(double v) {return Math.max(0,Math.min(1,v));}

    /** What a beach is made of: the natural ground list plus the mod's own sands (which are not all in {@code #minecraft:sand}). */
    static boolean beachGround(BlockState state) {
        return DecoGround.natural(state)||state.is(RockContent.SANDS_TAG);
    }
    static boolean sandy(BlockState state) {
        return state.is(BlockTags.SAND)||state.is(RockContent.SANDS_TAG);
    }
    static boolean sandOrGravel(BlockState state) {
        return sandy(state)||state.is(Blocks.GRAVEL)||state.is(RockContent.GRAVELS_TAG);
    }
    /** The rock a mussel bed can replace: plain stone of the overworld and the mod's rocks, never an ore or a built block. */
    static boolean rock(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(RockContent.ROCKS_TAG);
    }

    /** A 1-in-{@code n} choice by weight from a roll in [0,1): the 1-based result. */
    static int pick(double roll,int[] weights) {
        int total=0;
        for(int w:weights) total+=w;
        double at=roll*total;
        for(int i=0;i<weights.length;i++) {
            at-=weights[i];
            if(at<0) return i+1;
        }
        return weights.length;
    }

    /** Noise.value is signed. Map it to [0,1] before stretching deviations from the middle by 1.6. */
    private static boolean inPatch(double noise,double share) {
        return clamp(.5+.8*noise)<share;
    }
    static boolean open(long seed,long salt,int x,int z,double scale,double share) {
        return inPatch(Noise.value(seed^salt,x/scale,0,z/scale),share);
    }

    /** {@code cold = 1} below temperature .55 and falling to .35 at .8 (and staying there). */
    static double cold(double temperature) {return 1-.65*clamp((temperature-.55)/.25);}
    static double productive(double productivity) {return .5+.5*clamp(productivity/.6);}

    /** Water, still or flowing: asked of the fluid type, not of a tag (a tag is only bound in a running game). */
    static boolean water(net.minecraft.world.level.material.FluidState f) {
        return f.is(net.minecraft.world.level.material.Fluids.WATER);
    }
    /** Sea water or the ice it froze into: the freeze pass of a cold coast runs per chunk, so an undecorated neighbour reads water and a decorated one ice. */
    static boolean seaSurface(DecoGround g,int x,int y,int z) {
        // A single region read supplies both the fluid and the ice left by a neighbour's freeze pass.
        var state=g.anywhere(x,y,z);
        if(state.isAir()) return false;
        var fluid=state.getFluidState();
        return water(fluid)||(fluid.isEmpty()&&DecoGround.frozenWater(state));
    }
    /** A raised lake also has water at sea level. Check the block above that line
     *  even for submerged faces, counting ice the same before and after a neighbour freezes. */
    static boolean seaWaterCell(DecoGround g,DecoSite site,int x,int y,int z) {
        int sea=site.sea();
        if(y>sea||!seaSurface(g,x,y,z)||g.wetOrFrozen(x,sea+1,z)) return false;
        // The chunk gate can see a different inlet. A submerged face needs its own
        // continuous water column up to the tide line, including a frozen surface.
        for(int above=y+1;above<=sea;above++) if(!seaSurface(g,x,above,z)) return false;
        return Double.isNaN(site.riverWater(x,z));
    }
    /** Whether a column within {@link #SEA_NEAR} blocks has the sea at its surface: water at {@code sea} with nothing wet over it. */
    static boolean seaNear(DecoGround g,DecoSite site,int x,int z) {
        int sea=site.sea();
        for(int dz=-SEA_NEAR;dz<=SEA_NEAR;dz++) for(int dx=-SEA_NEAR;dx<=SEA_NEAR;dx++) {
            int ax=x+dx,az=z+dz;
            if(seaWaterCell(g,site,ax,sea,az)) return true;
        }
        return false;
    }

    @FunctionalInterface interface SeaCell {boolean at(int x,int z);}

    /** A narrow inlet or the last wet column in a neighbour can be the only sea within wrack range. */
    static boolean hasSea(int minX,int minZ,SeaCell surface) {
        for(int z=-SEA_NEAR;z<16+SEA_NEAR;z++) for(int x=-SEA_NEAR;x<16+SEA_NEAR;x++)
            if(surface.at(minX+x,minZ+z)) return true;
        return false;
    }

    static void place(DecoGround g,DecoSite site,int minX,int minZ) {
        int sea=site.sea();
        if(!hasSea(minX,minZ,(x,z)->seaSurface(g,x,sea,z))) return;
        // The ground as the pass found it: shells laid first must not hide the sand the wrack is judged on.
        int[] top=new int[256],floor=new int[256];
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            top[z*16+x]=g.top(minX+x,minZ+z);
            floor[z*16+x]=g.floor(minX+x,minZ+z);
        }
        shells(g,site,minX,minZ,floor);
        wrack(g,site,minX,minZ,top);
        mussels(g,site,minX,minZ,floor);
    }

    // ---------------------------------------------------------------- sea_shells

    private record Cand(double key,int x,int y,int z,int count,boolean wet,Object extra) {}
    private static final Comparator<Cand> ORDER=Comparator.comparingDouble(Cand::key).thenComparingInt(Cand::x)
            .thenComparingInt(Cand::z).thenComparingInt(Cand::y);

    private static void shells(DecoGround g,DecoSite site,int minX,int minZ,int[] floor) {
        int sea=site.sea();long seed=site.seed();
        var found=new ArrayList<Cand>();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int fl=floor[z*16+x];
            if(fl<sea-2||fl>sea+2) continue;
            int bx=minX+x,bz=minZ+z;
            var ground=g.get(bx,fl,bz);
            if(!sandy(ground)) continue;
            var cell=g.get(bx,fl+1,bz);
            boolean water=cell.is(Blocks.WATER)&&cell.getFluidState().isSource();
            if(!water&&!cell.isAir()) continue;
            if(!open(seed,SALT_SHELL_FIELD,bx,bz,6,.35)) continue;
            double temperature=site.temperature(bx,bz);
            double p=.03*productive(site.productivity(bx,bz))*(ground.is(WorldgenContent.CORAL_SAND)||temperature>.7?1.5:1);
            double roll=DecoDecoration.roll(seed,SALT_SHELL,bx,fl+1,bz);
            if(roll>=p||!site.strand(bx,bz)) continue;
            found.add(new Cand(roll/p,bx,fl+1,bz,pick(DecoDecoration.roll(seed,SALT_SHELL_COUNT,bx,fl+1,bz),SHELL_WEIGHTS),water,null));
        }
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(SHELL_CAP);
        for(var c:found) {
            if(budget.left()<=0) break;
            var state=SeaShellsBlock.laid(c.count,false,SeaShellsBlock.facingOf(DecoDecoration.roll(seed,SALT_SHELL_FACE,c.x,c.y,c.z)));
            if(DecoDecoration.layOn(g,c.x,c.y,c.z,state,c.wet,c.x,c.y-1,c.z,ShoreDeco::beachGround)) budget.take();
        }
    }

    // ---------------------------------------------------------------- beach_wrack

    private static boolean shoreBiome(DecoSite site,int x,int z) {
        ResourceKey<Biome> key=site.biome(x,z);
        return key!=null&&GroundCover.SHORE.contains(key);
    }

    private static void wrack(DecoGround g,DecoSite site,int minX,int minZ,int[] top) {
        int sea=site.sea();long seed=site.seed();
        boolean kelp=site.kelpNear();
        var found=new ArrayList<Cand>();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int t=top[z*16+x];
            if(t!=sea&&t!=sea+1) continue;
            int bx=minX+x,bz=minZ+z;
            if(!sandOrGravel(g.get(bx,t,bz))) continue;
            if(!open(seed,SALT_WRACK_LINE,bx,bz,12,.55)) continue;
            double p=.22*cold(site.temperature(bx,bz))*productive(site.productivity(bx,bz))*(kelp?1.6:1);
            double roll=DecoDecoration.roll(seed,SALT_WRACK,bx,t+1,bz);
            if(roll>=p) continue;
            if(!site.strand(bx,bz)&&!shoreBiome(site,bx,bz)) continue;
            if(!seaNear(g,site,bx,bz)) continue;
            found.add(new Cand(roll/p,bx,t+1,bz,pick(DecoDecoration.roll(seed,SALT_WRACK_SEG,bx,t+1,bz),WRACK_WEIGHTS),false,
                    DecoDecoration.HORIZONTAL[(int)(DecoDecoration.roll(seed,SALT_WRACK_FACE,bx,t+1,bz)*4)&3]));
        }
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(WRACK_CAP);
        for(var c:found) {
            if(budget.left()<=0) break;
            var state=DecoContent.Deco.BEACH_WRACK.defaultBlockState()
                    .setValue(BlockStateProperties.SEGMENT_AMOUNT,c.count).setValue(BlockStateProperties.HORIZONTAL_FACING,(Direction)c.extra);
            if(DecoDecoration.layOn(g,c.x,c.y,c.z,state,false,c.x,c.y-1,c.z,ShoreDeco::beachGround)) budget.take();
        }
    }

    // ---------------------------------------------------------------- mussel_bed

    private static final Direction[] FACES=Direction.values();

    /** DB-4: exposed stone at the spray line stays available to the later lichen pass.
     * A covered cliff face at the same height can still meet the sea sideways. */
    static boolean musselFace(DecoGround g,DecoSite site,int x,int y,int z) {
        if(y==site.sea()&&g.get(x,y+1,z).isAir()) return false;
        for(var d:FACES) {
            if(seaWaterCell(g,site,x+d.getStepX(),y+d.getStepY(),z+d.getStepZ())) return true;
        }
        return false;
    }

    private static void mussels(DecoGround g,DecoSite site,int minX,int minZ,int[] floor) {
        int sea=site.sea();long seed=site.seed();
        var found=new ArrayList<Cand>();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int fl=floor[z*16+x];
            if(fl<sea-2) continue;
            int bx=minX+x,bz=minZ+z;
            Boolean columnOk=null;
            for(int y=sea-2;y<=sea&&y<=fl;y++) {
                var here=g.get(bx,y,bz);
                if(!rock(here)) continue;
                if(!musselFace(g,site,bx,y,bz)) continue;
                if(columnOk==null) columnOk=musselColumn(g,site,bx,bz,fl);
                if(!columnOk) break;
                double f=Noise.value(seed^SALT_MUSSEL,bx/6.0,0,bz/6.0);
                if(!inPatch(f,.30)) continue;
                found.add(new Cand(f,bx,y,bz,0,false,null));
            }
        }
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(MUSSEL_CAP);
        for(var c:found) {
            if(budget.left()<=0) break;
            if(g.boxed(c.x,c.y,c.z)||DecoDecoration.snowLike(g.get(c.x,c.y+1,c.z))) continue;
            g.set(c.x,c.y,c.z,WorldgenContent.MUSSEL_BED.defaultBlockState());
            budget.take();
        }
    }

    /** The column half of the mussel rule: cold or temperate, productive, and a stony shore or a strand with a stone top. */
    private static boolean musselColumn(DecoGround g,DecoSite site,int x,int z,int floor) {
        if(site.temperature(x,z)>=.6||site.productivity(x,z)<.3) return false;
        var biome=site.biome(x,z);
        if(Biomes.STONY_SHORE.equals(biome)) return true;
        return rock(g.get(x,floor,z))&&site.strand(x,z);
    }
}
