package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

/** The repair stores see a single chunk. Only the generation region can check the other face of a seam. */
final class CaveEdgeRepair {
    private CaveEdgeRepair() {}

    static void set(WorldGenLevel level,BlockPos.MutableBlockPos pos,int x,int y,int z,BlockState state) {
        if(state.isAir()&&level instanceof WorldGenRegion region&&needsBarrier(region,pos,x,y,z)) {
            var old=region.getBlockState(pos.set(x,y,z));
            if(old.getFluidState().isEmpty()&&old.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,pos)) return;
        }
        level.setBlock(pos.set(x,y,z),state,2);
    }

    private static boolean needsBarrier(WorldGenRegion region,BlockPos.MutableBlockPos pos,int x,int y,int z) {
        return (x&15)==0&&keepWall(region,pos.set(x-1,y,z))
                ||(x&15)==15&&keepWall(region,pos.set(x+1,y,z))
                ||(z&15)==0&&keepWall(region,pos.set(x,y,z-1))
                ||(z&15)==15&&keepWall(region,pos.set(x,y,z+1));
    }

    private static boolean keepWall(WorldGenRegion region,BlockPos pos) {
        // A later pass from the far side of this chunk may see only structure metadata across
        // the seam. Leave the wall for a pass with both sides in its block write zone.
        if(!region.isWithinWriteZone(pos)||!region.hasChunk(pos.getX()>>4,pos.getZ()>>4)) return true;
        var state=region.getBlockState(pos);
        return state.getFluidState().isSourceOfType(Fluids.WATER)&&SeaCaveBlocks.protectedCell(state);
    }
}
