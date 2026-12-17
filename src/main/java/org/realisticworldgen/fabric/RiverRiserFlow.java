package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.BeaverColonies;
import org.realisticworldgen.planet.FallBlocks;
import org.realisticworldgen.planet.PlanetModel;

/** Keeps the generated water over a river's whole-block grade change a riffle rather than a new source.
 *
 * <p>A diagonal digital contour has inside corners. At such a corner two cells of the upper tread touch the thin water
 * over the lower tread, and vanilla's infinite-source rule turns that thin water into a source. The next corner then does
 * the same and the river climbs its bank. The former repair put a full-height stone plug in the lower tread, which was the
 * visible block border reported from play. This rule changes only a source result inside the immutable model's own riser:
 * the column must be river water, the queried block must be above its lower source plane, and two cardinal river columns
 * must reach that height. Lakes, ordinary level river water, falls with their own source, and player water elsewhere keep
 * vanilla's result.</p> */
public final class RiverRiserFlow {
    private RiverRiserFlow() {}
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};

    /** Vanilla's replacement source, or the authored flowing/falling state at one exact river riser cell. */
    public static FluidState retainFlow(ServerLevel level,BlockPos pos,BlockState state,FluidState vanilla) {
        // getNewLiquid is asked about AIR before spreadTo writes the newly-created source. Existing non-source water is
        // the other path. Never reinterpret waterlogged or occupied blocks, and never replace another fluid.
        if((!state.isAir()&&!state.is(Blocks.WATER))||!vanilla.isSourceOfType(Fluids.WATER)
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return vanilla;
        return retainFlow(state,vanilla,profile(generator.model(),pos.getX(),pos.getY(),pos.getZ()));
    }

    /** The live-state half of {@link #retainFlow(ServerLevel, BlockPos, BlockState, FluidState)}, kept independently
     * testable: getNewLiquid asks it both for an existing water block and for AIR before spreadTo writes that block. */
    static FluidState retainFlow(BlockState state,FluidState vanilla,int profile) {
        if((!state.isAir()&&!state.is(Blocks.WATER))||!vanilla.isSourceOfType(Fluids.WATER))return vanilla;
        if(profile<0)return vanilla;
        return profile==8?Fluids.FLOWING_WATER.getFlowing(8,true):Fluids.FLOWING_WATER.getFlowing(7,false);
    }

    /** LiquidBlock.LEVEL (1 at the lip, 8 in the falling sheet), or -1 where vanilla source conversion is untouched. */
    static int profile(PlanetModel model,int x,int y,int z) {
        var sample=model.column(x,z);
        if(!Double.isFinite(sample.riverWater()))return -1;
        // A channel can share a plan-view column, and even a water plane, with a lake. That standing-water authority
        // keeps vanilla source behaviour; this hook is only for the surface river's digital grade transition.
        var face=model.grid.facePoint(x,z);
        double gx=(face.u()+1)*model.grid.n*.5-.5,gz=(face.v()+1)*model.grid.n*.5-.5;
        if(Double.isFinite(model.lakes.water(model.grid,face.face(),gx,gz,sample.height()))
                ||Double.isFinite(sample.water())&&sample.water()>sample.riverWater()+1e-6)return -1;
        int own=BeaverColonies.stream(sample);
        if(own==Integer.MIN_VALUE||y<=own)return -1;
        int higher=0,need=Integer.MIN_VALUE;
        for(var d:SIDES) {
            int nx=x+d[0],nz=z+d[1],top=BeaverColonies.stream(model.column(nx,nz));
            need=Math.max(need,top);
            if(top>=y)higher++;
            else {var nearFall=FallBlocks.of(model,nx,nz);if(nearFall!=null&&nearFall.at(y)==FallBlocks.SOURCE)higher++;}
        }
        if(higher<2||y>need)return -1;
        // A named fall owns its pool and curtain. Its source is deliberate and must not be reclassified as a grade riffle.
        var fall=FallBlocks.of(model,x,z);
        if(fall!=null&&fall.at(y)==FallBlocks.SOURCE)return -1;
        return y<need?8:1;
    }

    /** Pure shape of the same decision, used to keep its boundary cases independent of a world or fluid engine. */
    static int profile(int own,int y,int... neighbours) {
        if(y<=own)return -1;int higher=0,need=Integer.MIN_VALUE;
        for(int top:neighbours){need=Math.max(need,top);if(top>=y)higher++;}
        return higher>=2&&y<=need?(y<need?8:1):-1;
    }
}
