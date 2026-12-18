package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.realisticworldgen.fabric.CaveRiverBackwaterSpread;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FlowingFluid.class)
public abstract class CaveRiverBackwaterSpreadMixin {
    @Inject(method="spreadTo",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$boundedSpread(LevelAccessor level,BlockPos pos,BlockState before,
                                                  Direction direction,FluidState offered,CallbackInfo ci) {
        if(level instanceof ServerLevel server&&CaveRiverBackwaterSpread.intercept(server,pos,before,direction,offered))
            ci.cancel();
    }

    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$holdLip(ServerLevel level,BlockPos pos,BlockState block,FluidState state,CallbackInfo ci) {
        if(CaveRiverBackwaterSpread.holds(level,pos,state))ci.cancel();
    }
}
