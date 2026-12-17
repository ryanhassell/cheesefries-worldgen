package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Weather-owned water ice. Its block identity separates seasonal freezing from authored and player-placed vanilla ice. */
public final class SeasonalIceBlock extends IceBlock {
    public SeasonalIceBlock(Properties properties) {super(properties);}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        super.randomTick(state,level,pos,random);
        if(level.getBlockState(pos).is(this)
                &&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator
                &&SeasonalIceService.warmEnough(level,generator.model(),pos))melt(state,level,pos);
    }

    /** Called only after the loaded-column warm-time check proves this exact weather-owned block is still present. */
    void meltSeasonally(ServerLevel level,BlockPos pos) {
        var state=level.getBlockState(pos);
        if(state.is(this))melt(state,level,pos);
    }
}
