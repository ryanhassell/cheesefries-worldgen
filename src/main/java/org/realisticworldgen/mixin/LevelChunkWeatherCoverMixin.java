package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.SeasonalIceService;
import org.realisticworldgen.fabric.WeatherLoggedCoverAccess;
import org.realisticworldgen.fabric.WeatherSurfaceCoatingAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Exact host changes retire only the attached cover; the native mutation itself remains vanilla. */
@Mixin(LevelChunk.class)
abstract class LevelChunkWeatherCoverMixin {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void rwg$weatherCoverHostChanged(BlockPos pos,BlockState state,int flags,
                                             CallbackInfoReturnable<BlockState> cir) {
        BlockState oldState=cir.getReturnValue();
        if(oldState!=null) {
            SeasonalIceService.changed((LevelChunk)(Object)this,pos,oldState,state);
            WeatherLoggedCoverAccess.hostChanged((LevelChunk)(Object)this,pos,oldState,state);
            WeatherSurfaceCoatingAccess.hostChanged((LevelChunk)(Object)this,pos,oldState,state);
        }
    }
}
