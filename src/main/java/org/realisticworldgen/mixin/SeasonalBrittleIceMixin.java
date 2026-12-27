package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BrittleIceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import org.realisticworldgen.fabric.SeasonalIceService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Weather ice has a water source underneath the cracks. Cave and placed brittle ice still shatter into air. */
@Mixin(BrittleIceBlock.class)
abstract class SeasonalBrittleIceMixin {
    @Inject(method="melt",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$breakThrough(BlockState state,Level level,BlockPos pos,CallbackInfo ci) {
        if(level instanceof ServerLevel server&&SeasonalIceService.frozenSource(server,pos)
                &&level.getBlockState(pos).is(Blocks.BRITTLE_ICE)) {
            if(level.setBlockAndUpdate(pos,Blocks.WATER.defaultBlockState())) {
                level.levelEvent(2001,pos,Block.getId(state));
                // Preserve the vibration from vanilla destroyBlock while restoring the source directly.
                level.gameEvent(GameEvent.BLOCK_DESTROY,pos,GameEvent.Context.of(state));
            }
            ci.cancel();
        }
    }
}
