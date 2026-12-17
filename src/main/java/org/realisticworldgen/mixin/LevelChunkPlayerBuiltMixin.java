package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.EruptionWritesLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * VO-6: the block-change hook of the eruption policy's per-chunk builtMask. After a chunk's block changed, a player-built block
 * (tag {@code realistic_worldgen:player_built}) marks its 4x4x4 cell so the deny box sees a plank placed a second ago. The test
 * for the tag comes first and is a set lookup, so the cost on every other block change is one lookup.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkPlayerBuiltMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void rwg$eruptionMask(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> result) {
        if (result.getReturnValue() != null) {
            EruptionWritesLevel.blockChanged((LevelChunk) (Object) this, pos, state);
        }
    }
}
