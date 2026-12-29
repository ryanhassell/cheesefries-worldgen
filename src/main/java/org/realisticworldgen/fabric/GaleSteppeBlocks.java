package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.GaleSteppe;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Wetlands;

/** SB-GS2. The ground of a gale steppe ({@link GaleSteppe}), over any block store so the generator lays a chunk and a test lays it in
 *  memory by the same code.
 *
 *  <ul>
 *  <li>THE GRASS. Dry grass on the open ground, {@code wind_combed_grass} on 35 to 60 percent of the tops, each leaning the way the
 *      planet's wind blows at its column ({@link GaleSteppe#headingIndex}, one of eight headings), vanilla short dry grass between,
 *      and on the crests where the wind is strongest bare coarse dirt and gravel where the grass could not hold.</li>
 *  <li>THE BLOWOUTS. Each {@link GaleSteppe.Blowout} the law places is dug out of the ground to its own floor, pan by pan, so the floors
 *      are at different depths, and floored with the sand and gravel the wind left. The sand it lifted is a LUNETTE heaped on the
 *      downwind rim only, a broken crest and not a ridge.</li>
 *  <li>THE LEE BUSHES. The wind decides what stands taller than grass: a vanilla bush survives only in the lee of a lunette, and only
 *      there, so the steppe is bare of shrubs everywhere the gale reaches freely.</li>
 *  </ul>
 *  Only the chunk's own columns are read or written, and every decision is a pure function of the planet and the coordinates, so a
 *  chunk lays the same blocks whichever neighbour was made first. Nothing is laid on a hollow (a one-block shell over air) or on water. */
public final class GaleSteppeBlocks {
    private GaleSteppeBlocks() {}
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** Whether a column is the steppe's: the generator answers with the biome the chunk holds there, a test with the law's own weight. */
    public interface Claim {
        boolean at(int blockX,int blockZ);
        /** Only new presets opt in. Unmarked saves retain their original relief. */
        default boolean tapered() {return false;}
        /** Same model mask on both sides of every chunk edge. Never authorizes a write. */
        default boolean shape(int x,int z) {return true;}
    }
    /** The built surface can differ from the rounded model height. A quart on
     *  either side of it may belong to another biome, so soften the rim there. */
    static boolean inBand(int y,java.util.function.IntPredicate owned) {
        if(!owned.test(y)) return false;
        for(int d=1;d<=4;d++) if(!owned.test(y-d)||!owned.test(y+d)) return false;
        return true;
    }
    /** The distance to excluded ground changes by at most one per horizontal step.
     *  Cache one answer per position, even when several cuts or sand heaps share a rim. */
    static final class Rim {
        private static final int PAD=5,WIDTH=16+2*PAD; // deepest cut 6, so only distances 1..5 can lower it
        private final int minX,minZ;
        private final Claim mask;
        private final byte[] known=new byte[WIDTH*WIDTH];
        Rim(int minX,int minZ,Claim mask) {this.minX=minX;this.minZ=minZ;this.mask=mask;}
        boolean inside(int x,int z) {
            int i=(z+PAD)*WIDTH+x+PAD;
            if(known[i]==0) known[i]=(byte)(mask.at(minX+x,minZ+z)?1:-1);
            return known[i]>0;
        }
        int limit(int x,int z,int amount) {
            if(amount<=1||!inside(x,z)) return 1;
            for(int r=1;r<amount&&r<=PAD;r++) for(int dx=-r;dx<=r;dx++) {
                int dz=r-Math.abs(dx);
                if(!inside(x+dx,z+dz)||dz!=0&&!inside(x+dx,z-dz)) return r;
            }
            return amount;
        }
    }
    /** What a test changes to prove a rule necessary: the real build is NONE. */
    enum Mutant {NONE,RANDOM_FACING,NO_WATER_GUARD,NO_AIR_GUARD}
    /** The model's water level at a block ({@code NEGATIVE_INFINITY} for none): a lake or sea surface, a river within two and a half half-widths
     *  (the generator rebuilds the channel there), or a wetland (water at about its ground). A test may stand a made-up water in its place. */
    public interface WaterAt {double level(int blockX,int blockZ);}
    /** A hollow is not dug to a floor at or below the water of any column this near (the deepest hollow is 6, plus 3 for the wall and the bank). */
    static final int WATER_GUARD=9,SPAN=16+2*WATER_GUARD;

    /** The water level the model has at a block, from the model alone (never a neighbouring chunk). */
    static double modelWater(PlanetModel model,int bx,int bz) {
        var s=model.column(bx,bz);int sea=model.config.seaLevel();
        double lvl=Double.NEGATIVE_INFINITY;
        if(Double.isFinite(s.water())) lvl=s.water();
        if(Double.isFinite(s.riverWater())&&s.riverWater()>sea&&s.channelDistance()<2.5) lvl=Math.max(lvl,s.riverWater());
        if(s.wetland()>=Wetlands.BIOME_BAR) lvl=Math.max(lvl,s.top());
        if(s.height()<=sea) lvl=Math.max(lvl,sea);
        return lvl;
    }
    static final long SALT=0x6A1E_B10CL;

    /** Combed grass, a column's share, from 35 percent in the thin patches to 60 in the thick. */
    public static double combedShare(double patch) {return .35+.25*patch;}

    public static void build(PlanetModel model,GaleSteppe gale,int minX,int minZ,int minY,int maxY,
                             java.util.function.IntBinaryOperator ground,Claim claim,Store store) {
        build(model,gale,minX,minZ,minY,maxY,ground,claim,store,Mutant.NONE,null);
    }

    static void build(PlanetModel model,GaleSteppe gale,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,Claim claim,Store store,Mutant mutant,WaterAt waterOverride) {
        if(gale.cells()==0) return;
        WaterAt water=waterOverride!=null?waterOverride:(x,z)->modelWater(model,x,z);
        double[] levels=null;
        if(!(gale.reaches(minX,minZ)||gale.reaches(minX+15,minZ)||gale.reaches(minX,minZ+15)||gale.reaches(minX+15,minZ+15)||gale.reaches(minX+8,minZ+8))) return;
        int cell=GaleSteppe.SITE_CELL,pad=200;
        var blows=gale.blowoutsIn(Math.floorDiv(minX-pad,cell),Math.floorDiv(minZ-pad,cell),Math.floorDiv(minX+16+pad,cell),Math.floorDiv(minZ+16+pad,cell));
        var near=new java.util.ArrayList<GaleSteppe.Blowout>();
        for(var b:blows) if(b.x()+b.reach()>=minX&&b.x()-b.reach()<=minX+16&&b.z()+b.reach()>=minZ&&b.z()-b.reach()<=minZ+16) near.add(b);
        Rim rim=near.isEmpty()||!claim.tapered()?null:new Rim(minX,minZ,claim::shape);
        long seed=model.seed;
        var air=Blocks.AIR.defaultBlockState();
        var sand=Blocks.SAND.defaultBlockState();
        var gravel=Blocks.GRAVEL.defaultBlockState();
        var coarse=Blocks.COARSE_DIRT.defaultBlockState();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            if(!claim.at(bx,bz)) continue;
            int top=ground.applyAsInt(bx,bz);
            if(top<=minY+8||top>=maxY-12) continue;
            var surface=store.get(bx,top,bz);
            var under=store.get(bx,top-1,bz);
            if(!surface.getFluidState().isEmpty()||surface.isAir()||under.isAir()||!under.getFluidState().isEmpty()) continue;
            // OCEAN_FLOOR_WG can return a submerged bed even where the model is dry.
            // Check the actual water before cutting the bed or heaping sand over it.
            var above=store.get(bx,top+1,bz);
            if(!above.getFluidState().isEmpty()) continue;
            boolean rooted=surface.is(Blocks.GRASS_BLOCK)||surface.is(Blocks.DIRT)||surface.is(Blocks.COARSE_DIRT)||surface.is(Blocks.PODZOL)||surface.is(Blocks.SAND);
            long h=Noise.mix(seed^SALT^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0xC2B2AE3D27D4EB4FL));
            double u=Noise.unit(h),u2=Noise.unit(h^0x5DEECE66DL);
            // What the blowouts do to this column: the deepest hollow, the highest lunette, the best lee.
            double d=0,l=0,lee=0;
            for(var b:near) d=Math.max(d,b.depthAt(bx+.5,bz+.5));
            int dig=(int)Math.round(d);
            // Water beside the column: the floor stays above the highest water of the model within the guard distance. The depth is tapered by
            // the ground (a bank column with little ground over the water is dug little, a higher one more), never cut, so the outline stays ragged.
            if(dig>=1&&mutant!=Mutant.NO_WATER_GUARD) {
                if(levels==null) {
                    // The model's water at every block of the chunk and the guard distance around it (a pure function of the planet, no chunk read).
                    levels=new double[SPAN*SPAN];
                    for(int lz=0;lz<SPAN;lz++) for(int lx=0;lx<SPAN;lx++) levels[lz*SPAN+lx]=water.level(minX-WATER_GUARD+lx,minZ-WATER_GUARD+lz);
                }
                double wl=Double.NEGATIVE_INFINITY;
                for(int dz=0;dz<=2*WATER_GUARD;dz++) for(int dx=0;dx<=2*WATER_GUARD;dx++) wl=Math.max(wl,levels[(z+dz)*SPAN+x+dx]);
                if(Double.isFinite(wl)) dig=Math.min(dig,top-(int)Math.floor(wl)-1);
            }
            if(dig<1) for(var b:near) {l=Math.max(l,b.lunetteAt(bx+.5,bz+.5));lee=Math.max(lee,b.lee(bx+.5,bz+.5));}
            if(dig>=1) {
                if(rim!=null) dig=rim.limit(x,z,dig);
                // Dug as deep as the ground is solid and no deeper; the floor is the wind's own sand and gravel in patches.
                int floor=top;
                // A block lower only if the one under the new floor is solid too: a sand or gravel floor over air would fall.
                int need=mutant==Mutant.NO_AIR_GUARD?1:2;
                while(top-floor<dig&&floor-need>minY+6&&solid(store.get(bx,floor-1,bz))&&solid(store.get(bx,floor-need,bz))) floor--;
                for(int y=top;y>floor;y--) store.set(bx,y,bz,air);
                double kind=Noise.value(seed^SALT^7,bx/9.0,0,bz/9.0);
                store.set(bx,floor,bz,kind<-.25?coarse:kind>.45&&u<.6?gravel:sand);
                for(int y=top+1;y<=top+3;y++) clearPlant(store,bx,y,bz,air);
                // The odd tuft the hollow floor holds: nearly bare.
                if(u>.96&&floor<top) store.set(bx,floor+1,bz,Blocks.SHORT_DRY_GRASS.defaultBlockState());
                continue;
            }
            int heap=(int)Math.round(l);
            if(heap>=1) {
                if(rim!=null) heap=rim.limit(x,z,heap);
                store.set(bx,top,bz,sand);
                for(int y=top+1;y<=top+heap;y++) store.set(bx,y,bz,sand);
                for(int y=top+heap+1;y<=top+heap+2;y++) clearPlant(store,bx,y,bz,air);
                continue;
            }
            if(!rooted) continue;
            if(!above.isAir()&&!above.canBeReplaced()) continue;
            // Every outcome below replaces the old cover, including bare patches. Clear
            // only a matching upper half so tall grass cannot hang above the new cover.
            if(above.getBlock() instanceof DoublePlantBlock&&above.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.LOWER) {
                var upper=store.get(bx,top+2,bz);
                if(upper.is(above.getBlock())&&upper.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.UPPER)
                    store.set(bx,top+2,bz,upper.getFluidState().createLegacyBlock());
            }
            // A lee bush, only where a lunette shelters the ground: the wind decides what stands taller than grass.
            if(lee>0&&u<Math.min(.07,lee*.09)) {
                store.set(bx,top+1,bz,Blocks.BUSH.defaultBlockState());
                continue;
            }
            // The crests, where the wind is strongest, hold bare ground in patches: a little coarse dirt and gravel.
            double crest=Noise.value(seed^SALT^11,bx/61.0,0,bz/61.0);
            if(crest>.35&&u<.04+.11*Noise.clamp((crest-.35)/.4,0,1)) {
                store.set(bx,top,bz,u<.7*(.04+.11)?coarse:gravel);
                if(!above.isAir()) store.set(bx,top+1,bz,air);
                continue;
            }
            double patch=.5+.5*Noise.value(seed^SALT^13,bx/29.0,0,bz/29.0);
            double comb=combedShare(patch),dry=.10+.10*(1-patch);
            if(u<comb) {
                var heading=mutant==Mutant.RANDOM_FACING
                        ?WindCombedGrassBlock.Heading.values()[(int)(u2*8)%8]
                        :WindCombedGrassBlock.Heading.ofWindHeading(GaleSteppe.headingOf(gale.headingIndex(bx+.5,bz+.5)));
                store.set(bx,top+1,bz,SurfaceSixContent.WIND_COMBED_GRASS.defaultBlockState().setValue(WindCombedGrassBlock.HEADING,heading));
            } else if(u<comb+dry) store.set(bx,top+1,bz,Blocks.SHORT_DRY_GRASS.defaultBlockState());
            else if(!above.isAir()) store.set(bx,top+1,bz,air);
        }
    }
    private static boolean solid(BlockState s) {return !s.isAir()&&s.getFluidState().isEmpty();}
    private static void clearPlant(Store store,int x,int y,int z,BlockState air) {
        var over=store.get(x,y,z);
        if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(x,y,z,air);
    }
}
