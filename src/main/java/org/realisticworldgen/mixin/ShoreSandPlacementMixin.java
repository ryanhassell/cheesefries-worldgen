package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.GreisenContent;
import org.realisticworldgen.fabric.MineralDiscoveries;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.TepuiContent;
import org.realisticworldgen.fabric.WorldgenContent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Post-generation writes include falling sand, pistons and commands as well as BlockItem. */
@Mixin(LevelChunk.class)
public abstract class ShoreSandPlacementMixin {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void realisticWorldgen$placedSand(BlockPos pos,BlockState state,int flags,CallbackInfoReturnable<BlockState> result) {
        var old=result.getReturnValue();
        if(old==null||old.is(state.getBlock())) return;
        boolean rib=old.is(TepuiContent.QUARTZITE)||state.is(TepuiContent.QUARTZITE)
                ||state.is(Blocks.CALCITE)||state.is(GreisenContent.GREISEN);
        boolean sand=state.is(Blocks.SAND)||state.is(WorldgenContent.QUARTZ_PEBBLE_SAND);
        boolean flowers=old.getBlock() instanceof FlowerBlock||state.getBlock() instanceof FlowerBlock;
        if(!rib&&!sand&&!flowers) return;
        var chunk=(LevelChunk)(Object)this;
        if(chunk.getLevel() instanceof ServerLevel level&&level.dimension()==Level.OVERWORLD
                &&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator) {
            int sea=generator.config.seaLevel();
            if(flowers) MineralDiscoveries.changedIndicator(chunk,pos,old,state);
            if(sand) MineralDiscoveries.placedSand(chunk,pos,sea);
            if(rib) MineralDiscoveries.changedRib(chunk,pos,old,state,sea);
        }
    }
}
