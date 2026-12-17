package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import java.util.function.Predicate;

/** Short outdoor approach paths admit driven precipitation around eaves without searching or loading chunks. */
final class WeatherSurfaceCoatingExposure {
    static final int MAX_SIDE_APPROACH=4;
    private WeatherSurfaceCoatingExposure() {}

    static int mask(BlockGetter level,BlockPos pos,BlockState host,
                    Predicate<BlockPos> loaded,Predicate<BlockPos> sky) {
        if(!loaded.test(pos)||host.isAir()||!host.getFluidState().isEmpty())return 0;
        BlockPos above=pos.above();boolean overhead=loaded.test(above)&&sky.test(above);
        int approaches=0;
        for(var face:Direction.Plane.HORIZONTAL)if(outdoorApproach(level,pos,face,loaded,sky))
            approaches|=1<<face.get3DDataValue();
        if(!overhead&&approaches==0)return 0;
        // Only actual exposed candidates need native shape construction; buried rock exits above.
        var shape=WeatherLoggedCoverGeometry.nativeOutlineShape(level,pos,host);
        if(shape.isEmpty())return 0;
        var boxes=shape.toAabbs();int mask=overhead?1<<Direction.UP.get3DDataValue():0;
        for(var face:Direction.Plane.HORIZONTAL) {
            boolean internal=overhead&&boxes.stream().anyMatch(box->switch(face) {
                case NORTH->box.minZ>1e-7;case SOUTH->box.maxZ<1-1e-7;
                case WEST->box.minX>1e-7;case EAST->box.maxX<1-1e-7;default->false;
            });
            if(internal||(approaches&(1<<face.get3DDataValue()))!=0)mask|=1<<face.get3DDataValue();
        }
        return mask;
    }

    private static boolean outdoorApproach(BlockGetter level,BlockPos host,Direction face,
                                            Predicate<BlockPos> loaded,Predicate<BlockPos> sky) {
        for(int step=1;step<=MAX_SIDE_APPROACH;step++) {
            var probe=host.relative(face,step);if(!loaded.test(probe))return false;
            var state=level.getBlockState(probe);
            if(!state.getFluidState().isEmpty()||state.isFaceSturdy(level,probe,face.getOpposite()))return false;
            if(sky.test(probe))return true;
        }
        return false;
    }
}
