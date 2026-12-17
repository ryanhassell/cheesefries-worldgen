package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.season.CropSeasonGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** SN-17 (SEASONS.md 4.9 E12): a cold or snow-covered pumpkin or melon stem skips its growth tick (and its fruit). */
@Mixin(StemBlock.class)
public abstract class StemGrowthSeasonMixin {
    @Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
    private void realisticWorldgen$coldStemsRest(BlockState state, ServerLevel level, BlockPos pos, RandomSource random,
                                                 CallbackInfo info) {
        if (CropSeasonGate.blocksGrowth(level, pos, random)) info.cancel();
    }
}
