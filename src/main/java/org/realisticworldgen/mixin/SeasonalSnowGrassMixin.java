package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SpreadingSnowyBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.SurfaceSnowBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vanilla recognizes only minecraft:snow in its one-layer grass exception. */
@Mixin(SpreadingSnowyBlock.class)
public abstract class SeasonalSnowGrassMixin {
    @ModifyReturnValue(method = "canStayAlive", at = @At("RETURN"))
    private static boolean realisticWorldgen$winterGrass(boolean survives, BlockState plant, LevelReader level,
                                                         BlockPos pos, @Local(ordinal = 1) BlockState cover) {
        if (survives || !plant.is(Blocks.GRASS_BLOCK) || !(cover.getBlock() instanceof SurfaceSnowBlock))
            return survives;

        // canPropagate also calls this with a proposed grass state on dirt. Match vanilla spread under
        // one layer, but let only established grass overwinter under deeper drifts.
        return cover.getValue(SnowLayerBlock.LAYERS) == 1 || level.getBlockState(pos).is(Blocks.GRASS_BLOCK);
    }
}
