package org.realisticworldgen.fabric;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Glaciers;

import java.util.ArrayList;
import java.util.Comparator;

/** DECO-BLOCKS 2.3 (DB-5). {@code loose_pebbles} laid DRY on the small-stone country: a gravel bar of a river, a stony shore, a
 *  glacier's moraine, foreland and outwash, the foot of a scree, and the Adelie coast (the colony's pebble supply, which the
 *  penguin now takes from these cells one at a time: {@link Penguin#takePebble}).
 *
 *  <p>A column is a candidate when its TOP block (the heightmap's, so nothing, not a drop of water, not a leaf, stands over
 *  it) is ground of the kind and the cell over it is air. That alone keeps the world's pebbles off every bed under water: a
 *  gilded or redd cell is a bed block under a water cell, never a column's top, so a dry-only placer cannot touch one.
 *  Per-column chance is the best of the kinds that apply:
 *  <ul>
 *   <li>river gravel bar {@value #BAR}: the top is gravel, {@link DecoSite#margin} and the column is dry
 *       ({@code marginDepth <= 0}) with its ground block {@value #BAR_LOW} to {@value #BAR_HIGH} blocks above the river's top
 *       water block ({@code floor(riverWater)}); a gravel pit at or under the water level, however dry, is no bar;</li>
 *   <li>stony shore {@value #SHORE}: the {@code stony_shore} biome or the {@link DecoSite#strand}, on stone or gravel;</li>
 *   <li>moraine {@value #MORAINE}, foreland {@value #FORELAND}, outwash {@value #OUTWASH}: the {@link DecoSite#glacier} part, on stone or gravel;</li>
 *   <li>scree foot {@value #SCREE}: {@link DecoSite#talusFoot}, on stone or gravel;</li>
 *   <li>the Adelie coast {@value #ADELIE}: {@link DecoSite#adelieCoast}, on stone, cobble or gravel.</li>
 *  </ul>
 *  Count 1 to 4, weighted {@code 50/25/15/10}. Cap {@value #CAP} a chunk; when more qualify, the cap keeps the cells whose roll
 *  is lowest against their chance, so a capped chunk is thinned evenly. Every decision is a hash of the seed and the cell, so a
 *  chunk lays the same pebbles in any order of chunks. The block is waterloggable, so it may stand beside water. */
final class PebbleDeco {
    private PebbleDeco() {}

    static final int CAP=24;
    static final double BAR=.10,SHORE=.06,MORAINE=.08,FORELAND=.04,OUTWASH=.05,SCREE=.05,ADELIE=.15;
    /** The largest chance of any kind: a roll at or over it is no pebble whatever the site is. */
    static final double MAX_CHANCE=Math.max(Math.max(Math.max(BAR,SHORE),Math.max(MORAINE,FORELAND)),Math.max(Math.max(OUTWASH,SCREE),ADELIE));
    /** A bar's ground block stands this many blocks above the river's top water block. */
    static final int BAR_LOW=1,BAR_HIGH=2;
    /** Cumulative weights of 1, 2, 3 and 4 pebbles: 50/25/15/10. */
    private static final int[] COUNT_TO={50,75,90,100};
    private static final long SALT_SITE=0x9EB0100DL,SALT_COUNT=0x9EB0200DL;

    /** River gravel: the mod's gravels and vanilla gravel. */
    static boolean gravel(BlockState s) {return s.is(Blocks.GRAVEL)||s.is(RockContent.GRAVELS_TAG);}
    /** Stone, gravel, and the mod's rocks: the ground of a stony shore, a moraine, a scree foot. Never a block entity. */
    static boolean stoneOrGravel(BlockState s) {
        return !s.hasBlockEntity()&&(gravel(s)||s.is(BlockTags.BASE_STONE_OVERWORLD)||s.is(RockContent.ROCKS_TAG));
    }
    /** The Adelie coast's ground also takes cobble: the colony's old pebble ground. */
    static boolean adelieGround(BlockState s) {return stoneOrGravel(s)||s.is(Blocks.COBBLESTONE);}
    /** What the cell under a pebble may be, for the {@link DecoDecoration#supportOk} law: the union of the kinds' grounds. */
    static boolean anyGround(BlockState s) {return adelieGround(s);}

    private record Cand(double key,int x,int y,int z,int count) {}
    private static final Comparator<Cand> ORDER=Comparator.comparingDouble(Cand::key).thenComparingInt(Cand::x).thenComparingInt(Cand::z);

    /** 1 to 4 by {@code 50/25/15/10}, from the cell's hash. */
    static int count(long seed,int x,int y,int z) {
        int pick=(int)(DecoDecoration.roll(seed,SALT_COUNT,x,y,z)*100);
        for(int i=0;i<COUNT_TO.length;i++) if(pick<COUNT_TO[i]) return i+1;
        return COUNT_TO.length;
    }

    /** The chance of a pebble cell on the column whose top block is at {@code ty}, 0 when no kind applies. {@code top} is that block. */
    static double chance(DecoSite site,int x,int ty,int z,BlockState top) {
        double best=0;
        boolean stone=stoneOrGravel(top);
        if(stone) {
            if(site.strand(x,z)||Biomes.STONY_SHORE.equals(site.biome(x,z))) best=Math.max(best,SHORE);
            if(site.talusFoot(x,z)) best=Math.max(best,SCREE);
            Glaciers.Part part=site.glacier(x,z);
            if(part!=null) switch(part) {
                case MORAINE -> best=Math.max(best,MORAINE);
                case FORELAND -> best=Math.max(best,FORELAND);
                case OUTWASH -> best=Math.max(best,OUTWASH);
                default -> {}
            }
        }
        if(adelieGround(top)&&site.adelieCoast(x,z)) best=Math.max(best,ADELIE);
        if(gravel(top)&&site.margin(x,z)&&site.marginDepth(x,z)<=0) {
            double water=site.riverWater(x,z);
            if(Double.isFinite(water)) {
                int above=ty-(int)Math.floor(water);
                if(above>=BAR_LOW&&above<=BAR_HIGH) best=Math.max(best,BAR);
            }
        }
        return best;
    }

    static void place(DecoGround g,DecoSite site,int minX,int minZ) {
        long seed=site.seed();
        var found=new ArrayList<Cand>();
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            int ty=g.top(x,z);
            if(ty<=g.minY()+1||ty>=g.maxY()-3) continue;
            // The hash first: no kind's chance exceeds MAX_CHANCE, so the roll rejects about 85 % of the columns before any block or model read.
            double roll=DecoDecoration.roll(seed,SALT_SITE,x,ty+1,z);
            if(roll>=MAX_CHANCE) continue;
            var top=g.get(x,ty,z);
            if(!anyGround(top)||!g.get(x,ty+1,z).isAir()) continue;
            double chance=chance(site,x,ty,z,top);
            if(chance<=0) continue;
            if(roll<chance) found.add(new Cand(roll/chance,x,ty+1,z,count(seed,x,ty+1,z)));
        }
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(CAP);
        for(var c:found) {
            if(budget.left()<=0) break;
            var state=DecoContent.Deco.LOOSE_PEBBLES.defaultBlockState().setValue(LoosePebblesBlock.PEBBLES,c.count);
            if(DecoDecoration.layOn(g,c.x,c.y,c.z,state,false,c.x,c.y-1,c.z,PebbleDeco::anyGround)) budget.take();
        }
    }
}
