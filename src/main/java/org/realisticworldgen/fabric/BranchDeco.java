package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SegmentableBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.Set;
import java.util.function.Predicate;

/** DECO-BLOCKS 2.4 (DB-7). {@code fallen_branches}: dead sticks, a flat litter of one to three segments laid by generation in
 *  two places.
 *
 *  <ul>
 *   <li><b>Forest floor</b>: under a canopy ({@link DecoGround#canopied}) of a temperate or boreal forest biome
 *       ({@link #FOREST}: forest, flower forest, the birches, dark forest, pale garden, the taigas, windswept forest, cherry
 *       grove; never jungle, savanna, swamp, mangrove or wooded badlands), on dirt or grass whose cell above is air:
 *       {@value #FOREST_CHANCE} a column, x{@value #DENSE} in the dark forest and the old-growth keys. Cap {@value #FOREST_CAP}.</li>
 *   <li><b>Floodplain high-water line</b>: a river's margin column ({@link DecoSite#margin}) whose dry ground top stands one to
 *       three blocks over the river's water top (the bankfull line; inference, the model has no flood-stage field) in a
 *       tree-bearing or plains biome (somewhere a river can pick wood up), through a 9-block noise gate open 40 % of the time
 *       so the debris lies in drifts: {@value #FLOOD_CHANCE} a column. Cap {@value #FLOOD_CAP}.</li>
 *  </ul>
 *
 *  <p>The ground is found by walking DOWN from the heightmap top past air, leaves and logs, so a crown, a trunk and a hanging
 *  branch do not hide the soil; anything else on the way (a fern, a flower, a bush, a snow layer) is the thing in the cell
 *  and the column is skipped, because the litter is only laid in AIR. The cell laws (natural ground, no structure box, no
 *  snow, no water face-adjacent) are the frame's {@link DecoDecoration#layOn}. When more than a cap's worth of cells
 *  qualify, the cap keeps the ones whose roll is lowest against their chance, so a capped chunk is thinned evenly.
 *
 *  <p>{@link #layOnGround} and {@link #addSegment} are the per-cell helpers DB-9's storm branches call. */
final class BranchDeco {
    private BranchDeco() {}

    static final int FOREST_CAP=10,FLOOD_CAP=12;
    private static final int SNAG_PROBES=2;
    static final double FOREST_CHANCE=.025,DENSE=1.6,FLOOD_CHANCE=.06,FLOOD_GATE=.4;
    /** The edge of a floodplain drift, in blocks. */
    static final int DRIFT=9;
    /** How far the walk down from the heightmap top goes looking for the soil, in blocks (a tall crown). */
    static final int WALK=48;
    /** The bankfull line: the dry ground stands this many blocks over the water's top block, lowest and highest. */
    static final int LOW=1,HIGH=3;
    private static final long SALT_FOREST=0xB4A9C0DE01L,SALT_FLOOD=0xB4A9C0DE02L,SALT_GATE=0xB4A9C0DE03L,SALT_SEGMENTS=0xB4A9C0DE04L,SALT_FACING=0xB4A9C0DE05L;

    /** Temperate and boreal forest: the biomes whose floor drops dead wood. */
    static final Set<ResourceKey<Biome>> FOREST=Set.of(
            Biomes.FOREST,Biomes.FLOWER_FOREST,Biomes.BIRCH_FOREST,Biomes.OLD_GROWTH_BIRCH_FOREST,Biomes.DARK_FOREST,
            Biomes.PALE_GARDEN,Biomes.TAIGA,Biomes.SNOWY_TAIGA,Biomes.OLD_GROWTH_PINE_TAIGA,Biomes.OLD_GROWTH_SPRUCE_TAIGA,
            Biomes.WINDSWEPT_FOREST,Biomes.CHERRY_GROVE);
    /** Where the dead wood lies thicker: the dark forest and the old-growth keys. */
    static final Set<ResourceKey<Biome>> OLD=Set.of(
            Biomes.DARK_FOREST,Biomes.OLD_GROWTH_BIRCH_FOREST,Biomes.OLD_GROWTH_PINE_TAIGA,Biomes.OLD_GROWTH_SPRUCE_TAIGA);
    /** A wood source for the flood line: any tree-bearing biome (jungle and swamp rivers carry wood too) and the open plains. */
    static final Set<ResourceKey<Biome>> WOOD_SOURCE=wood();
    private static Set<ResourceKey<Biome>> wood() {
        var all=new java.util.HashSet<>(GroundCover.TREE_BEARING);
        all.add(Biomes.PLAINS);all.add(Biomes.SUNFLOWER_PLAINS);all.add(Biomes.MEADOW);
        return Set.copyOf(all);
    }

    /** The chance of a forest-floor branch on a canopied column of the biome; 0 for a biome that has none. */
    static double forestChance(ResourceKey<Biome> biome) {
        if(biome==null||!FOREST.contains(biome)) return 0;
        return OLD.contains(biome)?FOREST_CHANCE*DENSE:FOREST_CHANCE;
    }
    static boolean woodSource(ResourceKey<Biome> biome) {return biome!=null&&WOOD_SOURCE.contains(biome);}

    /** The ground a branch lies on: dirt or grass (the {@code #dirt} tag holds neither grass nor moss, so both are asked). */
    static boolean groundOk(BlockState state) {
        return state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS);
    }

    /** Whether the 9-block drift at the column is open: a cell hash, so the debris lies in patches along the bank. */
    static boolean driftOpen(long seed,int x,int z) {
        return DecoDecoration.roll(seed,SALT_GATE,Math.floorDiv(x,DRIFT),0,Math.floorDiv(z,DRIFT))<FLOOD_GATE;
    }

    /** The y of the soil under the column's crown, or {@link Integer#MIN_VALUE}: the first block under the heightmap top that is
     *  not air, leaves or a log. Not necessarily soil: the caller asks {@link #groundOk}. */
    static int ground(DecoGround g,int x,int z) {
        int y=g.top(x,z);
        for(int i=0;i<WALK&&y>g.minY()+1;i++,y--) {
            var s=g.get(x,y,z);
            if(s.isAir()||s.is(BlockTags.LEAVES)||s.is(BlockTags.LOGS)) continue;
            return y;
        }
        return Integer.MIN_VALUE;
    }

    /** Segments 1 to 3 at 40 / 40 / 20 from a uniform number. */
    static int segments(double u) {return u<.4?1:u<.8?2:3;}

    /** A fallen_branches state of the given segment count (1 to 4) and facing. */
    static BlockState state(int segments,Direction facing) {
        return DecoContent.Deco.FALLEN_BRANCHES.defaultBlockState()
                .setValue(SegmentableBlock.AMOUNT,Math.max(1,Math.min(4,segments))).setValue(BlockStateProperties.HORIZONTAL_FACING,facing);
    }

    /** The block with one more segment, up to four; null when it is no fallen_branches or is already full (DB-9's "add one to an existing block"). */
    static BlockState addSegment(BlockState existing) {
        if(!existing.is(DecoContent.Deco.FALLEN_BRANCHES)) return null;
        int n=existing.getValue(SegmentableBlock.AMOUNT);
        return n>=4?null:existing.setValue(SegmentableBlock.AMOUNT,n+1);
    }

    /** The per-cell helper: lay {@code segments} branches in the air cell over the soil block {@code (x,groundY,z)} under every
     *  frame law (natural dirt or grass, no box, no snow, no water beside). True when it wrote. */
    static boolean layOnGround(DecoGround g,int x,int groundY,int z,int segments,Direction facing) {
        return DecoDecoration.layOn(g,x,groundY+1,z,state(segments,facing),false,x,groundY,z,s->DecoGround.natural(s)&&groundOk(s));
    }

    private record Cand(double score,int x,int groundY,int z,boolean flood) {}

    static void place(DecoGround g,DecoSite site,int minX,int minZ) {
        long seed=site.seed();
        var forest=new ArrayList<Cand>();
        var flood=new ArrayList<Cand>();
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            var biome=site.biome(x,z);
            if(biome==null) continue;
            double fc=forestChance(biome);
            boolean floodOk=site.margin(x,z)&&woodSource(biome)&&driftOpen(seed,x,z);
            boolean forestOk=fc>0&&g.canopied(x,z);
            if(!forestOk&&!floodOk) continue;
            int gy=ground(g,x,z);
            if(gy==Integer.MIN_VALUE||!groundOk(g.get(x,gy,z))||!g.get(x,gy+1,z).isAir()) continue;
            if(forestOk) {
                double roll=DecoDecoration.roll(seed,SALT_FOREST,x,gy+1,z);
                if(roll<fc) forest.add(new Cand(roll/fc,x,gy,z,false));
            }
            if(floodOk) {
                double water=site.riverWater(x,z);
                if(Double.isFinite(water)) {
                    int over=gy-(int)Math.floor(water);
                    double roll=DecoDecoration.roll(seed,SALT_FLOOD,x,gy+1,z);
                    if(over>=LOW&&over<=HIGH&&roll<FLOOD_CHANCE) flood.add(new Cand(roll/FLOOD_CHANCE,x,gy,z,true));
                }
            }
        }
        lay(g,seed,forest,FOREST_CAP);
        lay(g,seed,flood,FLOOD_CAP);
    }

    /** The two-segment model occupies its west half when facing north. Turn that half
     *  against one exposed rock. Keep the roll when a side is unknown or obstructed. */
    static Direction snagFacing(DecoGround g,int x,int y,int z,Direction rolled,Predicate<BlockState> rock) {
        Direction wall=null;
        for(var side:DecoDecoration.HORIZONTAL) {
            int sx=x+side.getStepX(),sz=z+side.getStepZ();
            if(!g.inside(sx,sz)) return rolled;
            var state=g.get(sx,y,sz);
            if(state.isAir()||state.is(Blocks.SHORT_GRASS)||state.is(Blocks.FERN)) continue;
            if(wall!=null||g.boxed(sx,y,sz)||!rock.test(state)) return rolled;
            wall=side;
        }
        return wall==null?rolled:wall.getClockWise();
    }

    private static void lay(DecoGround g,long seed,ArrayList<Cand> found,int cap) {
        found.sort((a,b)->a.score!=b.score?Double.compare(a.score,b.score):a.z!=b.z?Integer.compare(a.z,b.z):Integer.compare(a.x,b.x));
        var budget=new DecoDecoration.Budget(cap);
        int probes=SNAG_PROBES;
        for(var c:found) {
            if(budget.left()<=0) break;
            int n=segments(DecoDecoration.roll(seed,SALT_SEGMENTS,c.x,c.groundY+1,c.z));
            var facing=DecoDecoration.HORIZONTAL[(int)(DecoDecoration.roll(seed,SALT_FACING,c.x,c.groundY+1,c.z)*4)&3];
            if(c.flood&&n==2&&probes>0) {
                probes--;
                facing=snagFacing(g,c.x,c.groundY+1,c.z,facing,LowlandRiverRocks::stone);
            }
            if(layOnGround(g,c.x,c.groundY,c.z,n,facing)) budget.take();
        }
    }
}
