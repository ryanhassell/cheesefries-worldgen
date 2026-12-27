package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.Fluids;

/** Shared by server surveys and the client's close-up shore sampler. */
public final class AtlasWater {
    private AtlasWater() {}

    /** Look only beneath surface cover in this loaded column. Snow, glaciers and
     * ice on dry land must not turn mountain terrain into water on the map. */
    public static boolean isFrozen(ChunkAccess chunk,BlockPos surface,BlockState top) {
        return isFrozenAbove(chunk,surface,top,Integer.MIN_VALUE);
    }

    // Compare the ice itself to sea level, not the snow or frost sitting on top of it.
    static boolean isFrozenAbove(ChunkAccess chunk,BlockPos surface,BlockState top,int minExclusive) {
        if(PowderSnowLayerBlock.isLayer(top)) {
            // A storm drift can span three blocks. Only the exposed segment may
            // be partial. Never look through a gap, soil or a second ice sheet.
            int limit=(PowderSnowStormPolicy.MAX_TOTAL_LAYERS+7)/8;
            for(int i=0;i<limit;i++) {
                surface=surface.below();
                top=chunk.getBlockState(surface);
                if(PowderSnowLayerBlock.layers(top)!=8) break;
            }
        } else if(top.getBlock() instanceof SnowLayerBlock
                ||top.getBlock() instanceof SurfaceFrostBlock||top.getBlock() instanceof FrostFlowerBlock) {
            surface=surface.below();
            top=chunk.getBlockState(surface);
        }
        if(surface.getY()<=minExclusive) return false;
        if(!(top.is(Blocks.ICE)||top.is(Blocks.BRITTLE_ICE)||top.is(Blocks.FROSTED_ICE)
                ||top.getBlock() instanceof SeasonalIceBlock)) return false;
        var below=chunk.getBlockState(surface.below()).getFluidState();
        return below.isSource()&&below.is(Fluids.WATER);
    }
}
