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

    /** Look only immediately beneath the surface in this loaded chunk. Snow, glaciers and
     * ice on dry land must not turn mountain terrain into water on the map. */
    public static boolean isFrozen(ChunkAccess chunk,BlockPos surface,BlockState top) {
        if(top.getBlock() instanceof SnowLayerBlock||top.getBlock() instanceof PowderSnowLayerBlock
                ||top.getBlock() instanceof SurfaceFrostBlock||top.getBlock() instanceof FrostFlowerBlock) {
            surface=surface.below();
            top=chunk.getBlockState(surface);
        }
        if(!(top.is(Blocks.ICE)||top.is(Blocks.BRITTLE_ICE)||top.is(Blocks.FROSTED_ICE)
                ||top.getBlock() instanceof SeasonalIceBlock)) return false;
        var below=chunk.getBlockState(surface.below()).getFluidState();
        return below.isSource()&&below.is(Fluids.WATER);
    }
}
