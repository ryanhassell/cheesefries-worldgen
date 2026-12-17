package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Speleothems;

/** DECO-BLOCKS DB-8 (design 2.5). THE CAVE PEARLS: one to four small calcite spheres on the bed of a shallow drip pool that lies under a calcite
 *  stalactite. A pure rule over {@link CaveDressing.Store} and a {@link Site} (the carve and the cave's environment as the dressing reads them), run by
 *  {@code CaveDressing} as a post-pass AFTER the columns, in the same store, so it sees the stalactites just laid.
 *
 *  <h3>The water-protection exception (the only one besides the pool bed)</h3>
 *  {@link CaveDressing} never turns a water cell, or a cell beside one, into anything that is not solid. A cave pearl block is laid INTO a water cell, and that is
 *  the one allowed exception, because the block is {@code waterlogged=true}: a waterlogged block's fluid state is the water SOURCE, so the cell is still a water source
 *  and the pool stays exactly the pool (the count of water sources in the store is identical before and after; the test proves it). The pearl block has no collision,
 *  so a swimmer, a flow or the pool's shape is untouched.
 *
 *  <h3>The rule</h3>
 *  A candidate is the bottom cell of a pool: a water source the carve made, a full solid under it, water one or two deep (the cell over it is air, or water with air
 *  over that). The pool's segment must drip ({@link #PEARL_DRIP}) and carry lime ({@link #CARBONATE}), must not be cold, and its host mineral must be CALCITE (the
 *  {@link Speleothems} family of limestone, karst and dolomite; gypsum water, a crystal cave's, lays no pearls). A calcite speleothem pointing down must hang in the
 *  air of the same column or of a column beside it (the drip that built the pearl). Then {@link #P} of the candidates take pearls, 1 to 4 by weights 15, 35, 35, 15,
 *  at most {@link #CAP} a chunk. Every decision is a hash of the position, so any chunk order lays the same. */
public final class CavePearls {
    private CavePearls() {}

    public static final double PEARL_DRIP=.35,CARBONATE=.5,P=.35;
    public static final int CAP=12;
    private static final long SALT=0xCE9A4E1L;
    private static final int[][] SIDES={{0,0},{1,0},{-1,0},{0,1},{0,-1}};

    /** What a pool's water is, as its segment of the cave says. {@code calcite}: the host mineral of the drip is CALCITE. */
    public record Water(double drip,double carbonate,boolean cold,boolean calcite) {}

    /** The carve and the environment, as the dressing reads them. */
    public interface Site {
        /** The spans of air-or-water of the column, as {@code SolverCarve.Volume#spans}: pairs of low and high y. */
        int[] spans(int x,int z);
        /** Whether the carve made this cell water. */
        boolean carvedWater(int x,int y,int z);
        /** The water of the pool whose bottom cell is (x, y, z) and whose air starts at {@code airY}; null where no segment owns it. */
        Water water(int x,int y,int z,int airY);
        /** A hash in [0,1) of a position and a salt, a pure function of both. */
        double hash(int x,int y,int z,long salt);
    }

    /** Lays the pearls of one chunk; returns the number of cells laid. */
    public static int lay(Site site,CaveDressing.Store store,CaveDressing.Reserve reserve,int minX,int minZ,int lo,int hi) {
        int laid=0;
        for(int x=minX;x<minX+16&&laid<CAP;x++) for(int z=minZ;z<minZ+16&&laid<CAP;z++) {
            int[] sp=site.spans(x,z);
            for(int k=0;k+1<sp.length&&laid<CAP;k+=2) {
                int y=sp[k],top=sp[k+1];
                if(y<lo||y>hi||reserve.at(x,y,z)||!site.carvedWater(x,y,z)||!isSource(store.get(x,y,z))) continue;
                if(!solidBed(store.get(x,y-1,z))) continue;
                // one or two deep: the next cell up is air, or water with air over it
                int air;
                if(store.get(x,y+1,z).isAir()) air=y+1;
                else if(isSource(store.get(x,y+1,z))&&store.get(x,y+2,z).isAir()) air=y+2;
                else continue;
                if(air>top||y+2>hi) continue;
                var w=site.water(x,y,z,air);
                if(w==null||!w.calcite()||w.cold()||w.drip()<PEARL_DRIP||w.carbonate()<CARBONATE) continue;
                if(!tipOver(store,minX,minZ,x,z,air,top)) continue;
                if(site.hash(x,y,z,SALT)>=P) continue;
                double u=site.hash(x,y,z,SALT^0x9EA125L);
                int n=u<.15?1:u<.50?2:u<.85?3:4;
                store.set(x,y,z,DecoContent.Deco.CAVE_PEARLS.defaultBlockState().setValue(CavePearlsBlock.PEARLS,n)
                        .setValue(CountedLitterBlock.WATERLOGGED,true));
                laid++;
            }
        }
        return laid;
    }

    /** A plain water source (the pool the carve filled), not a block that merely holds water. */
    static boolean isSource(BlockState s) {return s.is(Blocks.WATER)&&s.getFluidState().isSource();}
    static boolean solidBed(BlockState s) {
        return s.getFluidState().isEmpty()&&s.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
    }
    /** A calcite speleothem pointing down in the air of this column or of a column beside it (inside the chunk), between the pool's surface and the span's top. */
    static boolean tipOver(CaveDressing.Store store,int minX,int minZ,int x,int z,int airY,int top) {
        var calcite=SpeleoContent.speleothem(Speleothems.Family.CALCITE);
        for(var d:SIDES) {
            int cx=x+d[0],cz=z+d[1];
            if(cx<minX||cx>=minX+16||cz<minZ||cz>=minZ+16) continue;
            for(int y=airY;y<=top;y++) {
                var s=store.get(cx,y,cz);
                if(s.is(calcite)&&s.getValue(SpeleothemBlock.TIP_DIRECTION)==Direction.DOWN) return true;
            }
        }
        return false;
    }
}
