package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.realisticworldgen.fabric.RiverRiserFlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Prevents only an authored planet-river riser from becoming a new infinite source; see {@link RiverRiserFlow}. */
@Mixin(FlowingFluid.class)
public abstract class RiverRiserFlowMixin {
    @Inject(method="getNewLiquid(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/material/FluidState;",
            at=@At("RETURN"),cancellable=true)
    private void realisticWorldgen$keepRiverRiserFlowing(ServerLevel level,BlockPos pos,BlockState state,
                                                         CallbackInfoReturnable<FluidState> result) {
        result.setReturnValue(RiverRiserFlow.retainFlow(level,pos,state,result.getReturnValue()));
    }
}
