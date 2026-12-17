package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The lee (design 3.3.3): water behind an obstacle moves less. Pure over a {@link BlockGetter}, so the server and the
 * client read the same blocks and reach the same answer. Any block with a collision shape counts: a generated rock body,
 * an old world's lift column, a bank, a player's cobblestone.
 *
 * <p>Cost: {@link #factor} reads at most 6 blocks, {@link #blocked} at most 10, and {@link #probe} (both, as the push
 * asks) at most 10 in all, once per entity per {@link #CACHE_TICKS} ticks. Positions are the entity's own (a block centre
 * is x.5), looking along the unit water direction: the card's {@code floor(x + .5 - dir i)} would round a block centre
 * into the NEXT cell, so the cell {@code i} blocks upstream is {@code floor(x - dir i)}.</p>
 */
public final class RiverLee {
    private RiverLee() {}

    /** A current under this speed (b/t) has no lee: nothing to shelter from. */
    public static final double MIN_CURRENT=0.05;
    /** How long an entity's lee and blocked answers are kept, in ticks. */
    public static final int CACHE_TICKS=4;
    /** Upstream reach of the lee and of the boxed-in test, downstream reach of the boxed-in test, in blocks. */
    public static final int UPSTREAM=3,DOWNSTREAM=2;

    /** The two answers the push needs, from one probe of at most 10 block reads. */
    public record Probe(double lee,boolean blocked) {
        public static final Probe CLEAR=new Probe(0,false);
    }

    /**
     * The lee factor in [0,1] for the water at (x, y, z) running along the unit direction (dirX, dirZ): 1 directly behind
     * an obstacle, 2/3 one block further, 1/3 the next, 0 beyond. (The share of the current that is LEFT is 1 - 0.8 L:
     * 20 %, 47 %, 73 %.) An obstacle DOWNSTREAM of the body gives 0. At most 6 block reads.
     */
    public static double factor(BlockGetter level,double x,double y,double z,double dirX,double dirZ) {
        int up=upstream(level,x,y,z,dirX,dirZ);
        return up==0?0:1-(up-1)/(double)UPSTREAM;
    }

    /**
     * The water is boxed in, so it stands: 1 when a collision block is 1 to 2 blocks DOWNSTREAM (at y or y + 1) AND one
     * is 1 to 3 blocks upstream. An obstacle on one side only is no pool. At most 10 block reads.
     */
    public static boolean blocked(BlockGetter level,double x,double y,double z,double dirX,double dirZ) {
        return probe(level,x,y,z,dirX,dirZ).blocked();
    }

    /** Lee and blocked together, at most 10 block reads in all (the upstream scan is shared). */
    public static Probe probe(BlockGetter level,double x,double y,double z,double dirX,double dirZ) {
        int up=upstream(level,x,y,z,dirX,dirZ);
        if(up==0)return Probe.CLEAR;
        double lee=1-(up-1)/(double)UPSTREAM;
        return new Probe(lee,downstream(level,x,y,z,dirX,dirZ));
    }

    /**
     * For fish and otters (RL-20, RL-25): the nearest water cell W at 1 to 3 cells along {@code up} and -2 to +2 along
     * {@code normal} (unit horizontal cell steps) whose upstream neighbour (W + up) has a collision block, as a packed
     * {@link BlockPos#asLong} at the entity's own y; {@link Long#MIN_VALUE} when there is none. Candidates are tried
     * nearest first (depth, then sideways distance), ONE block read each (the obstacle test), so at most 15 reads. W is
     * taken as open water: a solid W would have been found as the obstacle of the candidate one cell nearer in its own
     * column, except at depth 1, which is the entity's immediate neighbour.
     */
    public static long pocketNear(BlockGetter level,BlockPos pos,int upX,int upZ,int normalX,int normalZ) {
        BlockPos.MutableBlockPos at=new BlockPos.MutableBlockPos();
        for(int d=1;d<=UPSTREAM;d++)
            for(int s=0;s<=2;s++)
                for(int sign=1;sign>=(s==0?1:-1);sign-=2) {
                    int side=s*sign;
                    int wx=pos.getX()+upX*d+normalX*side,wz=pos.getZ()+upZ*d+normalZ*side;
                    if(solid(level,at.set(wx+upX,pos.getY(),wz+upZ)))return BlockPos.asLong(wx,pos.getY(),wz);
                }
        return Long.MIN_VALUE;
    }

    /** The number of cells upstream, 1 to 3, of the nearest collision block (y or y + 1), or 0 when none. At most 6 reads. */
    static int upstream(BlockGetter level,double x,double y,double z,double dirX,double dirZ) {
        BlockPos.MutableBlockPos at=new BlockPos.MutableBlockPos();
        int by=(int)Math.floor(y);
        for(int i=1;i<=UPSTREAM;i++) {
            int bx=(int)Math.floor(x-dirX*i),bz=(int)Math.floor(z-dirZ*i);
            if(solid(level,at.set(bx,by,bz))||solid(level,at.set(bx,by+1,bz)))return i;
        }
        return 0;
    }

    /** A collision block 1 to 2 cells along +dir, at y or y + 1. At most 4 reads. */
    private static boolean downstream(BlockGetter level,double x,double y,double z,double dirX,double dirZ) {
        BlockPos.MutableBlockPos at=new BlockPos.MutableBlockPos();
        int by=(int)Math.floor(y);
        for(int i=1;i<=DOWNSTREAM;i++) {
            int bx=(int)Math.floor(x+dirX*i),bz=(int)Math.floor(z+dirZ*i);
            if(solid(level,at.set(bx,by,bz))||solid(level,at.set(bx,by+1,bz)))return true;
        }
        return false;
    }

    private static boolean solid(BlockGetter level,BlockPos pos) {
        BlockState state=level.getBlockState(pos);
        return !state.getCollisionShape(level,pos).isEmpty();
    }
}
