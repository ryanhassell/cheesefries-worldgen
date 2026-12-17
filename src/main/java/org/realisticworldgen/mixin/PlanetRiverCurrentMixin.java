package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RiverCurrentRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Gives exact authored river water one downstream vector; all other fluids retain vanilla flow. */
@Mixin(FlowingFluid.class)
public abstract class PlanetRiverCurrentMixin {
    @Inject(method="getFlow(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/material/FluidState;)Lnet/minecraft/world/phys/Vec3;",
            at=@At("RETURN"),cancellable=true)
    private void realisticWorldgen$riverCurrent(BlockGetter level,BlockPos pos,FluidState state,
                                                 CallbackInfoReturnable<Vec3> result) {
        // Authored surface channels are source columns. A later falling/flowing state keeps vanilla's vertical or
        // gradient vector even when it happens to occupy the same coordinate.
        if(state.getType()!=net.minecraft.world.level.material.Fluids.WATER||!state.isSource())return;
        Vec3 current=RiverCurrentRuntime.flow(level,pos);
        result.setReturnValue(RiverCurrentRuntime.selectFlow(state,result.getReturnValue(),current));
    }
}
