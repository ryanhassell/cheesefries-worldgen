package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.OpalExperiment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BrewingStandBlockEntity.class)
abstract class OpalStandMixin extends BaseContainerBlockEntity implements OpalExperiment.Stand {
    protected OpalStandMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) { super(type, pos, state); }

    @Shadow private int brewTime;
    @Unique private OpalExperiment realisticWorldgen$opal;

    @Override public void realisticWorldgen$offer(ServerPlayer supplier) {
        // No takeover of a brew already counting down, even with an identical replacement.
        if (brewTime == 0) realisticWorldgen$opal = OpalExperiment.start(supplier, this);
    }

    @Override public void setChanged() {
        // Keep the witness only across dirty notifications with all five slots intact.
        if (realisticWorldgen$opal != null && !realisticWorldgen$opal.unchanged(this))
            realisticWorldgen$opal = null;
        super.setChanged();
    }

    @Override public void realisticWorldgen$settle(boolean brewed) {
        if (realisticWorldgen$opal == null) return;
        if (brewTime != 0) {
            realisticWorldgen$opal.fuelTick(this);
            return;
        }
        var batch = realisticWorldgen$opal;
        realisticWorldgen$opal = null;
        if (brewed) batch.finish((BrewingStandBlockEntity)(Object)this);
    }

    @Inject(method = "doBrew", at = @At("RETURN"), require = 1, allow = 1)
    private static void realisticWorldgen$spent(ServerLevel level, BlockPos pos, BrewingStandBlockEntity stand,
                                                CallbackInfo ci) {
        ((OpalExperiment.Stand)stand).realisticWorldgen$settle(true);
    }

    @Inject(method = "serverTick", at = @At("TAIL"), require = 1, allow = 1)
    private static void realisticWorldgen$expire(ServerLevel level, BlockPos pos, BlockState state,
                                                 BrewingStandBlockEntity stand, CallbackInfo ci) {
        // No fuel, no matching recipe, or interrupted. A later batch cannot inherit this proof.
        ((OpalExperiment.Stand)stand).realisticWorldgen$settle(false);
    }
}
