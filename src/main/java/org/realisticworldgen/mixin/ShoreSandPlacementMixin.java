package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.MineralDiscoveries;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Post-generation writes include falling sand, pistons and commands as well as BlockItem. */
@Mixin(LevelChunk.class)
public abstract class ShoreSandPlacementMixin {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void realisticWorldgen$placedSand(BlockPos pos,BlockState state,int flags,CallbackInfoReturnable<BlockState> result) {
        if(!state.is(Blocks.SAND)||result.getReturnValue()==null||result.getReturnValue().is(Blocks.SAND)) return;
        var chunk=(LevelChunk)(Object)this;
        if(chunk.getLevel() instanceof ServerLevel level&&level.dimension()==Level.OVERWORLD
                &&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)
            MineralDiscoveries.placedSand(chunk,pos,generator.config.seaLevel());
    }
}
