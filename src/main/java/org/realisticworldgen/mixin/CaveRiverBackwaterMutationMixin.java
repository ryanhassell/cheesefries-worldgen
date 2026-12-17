package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.CaveRiverBackwaterLevelAccess;
import org.realisticworldgen.fabric.CaveRiverBackwaterMutationRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Final loaded server-chunk mutation seam: player actions, commands, pistons, explosions and fluid ticks converge here. */
@Mixin(LevelChunk.class)
public abstract class CaveRiverBackwaterMutationMixin {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void realisticWorldgen$backwaterMutation(BlockPos pos,BlockState state,int flags,CallbackInfoReturnable<BlockState> result){
        var before=result.getReturnValue();if(before==null||before==state||before.equals(state)||CaveRiverBackwaterLevelAccess.internalWriteInProgress())return;
        var chunk=(LevelChunk)(Object)this;if(chunk.getLevel() instanceof ServerLevel level&&level.hasChunk(Math.floorDiv(pos.getX(),16),Math.floorDiv(pos.getZ(),16)))CaveRiverBackwaterMutationRegistry.changed(level,pos);
    }
}
