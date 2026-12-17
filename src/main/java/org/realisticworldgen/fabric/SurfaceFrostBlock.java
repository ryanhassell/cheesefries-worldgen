package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.SurfaceCondensation;
import org.realisticworldgen.planet.SurfaceFrostLifecycle;

/** Weather-owned thin frost. Its distinct block identity is the persisted ownership marker. */
public final class SurfaceFrostBlock extends MultifaceBlock {
    public SurfaceFrostBlock(Properties properties) {super(properties);}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        var clock=WeatherClockService.observe(level);long tick=clock.processedWeatherTick();
        double frost=SurfaceCondensation.sampleWithSunOffset(generator.model(),pos.getX()+.5,pos.getZ()+.5,tick,
            clock.sunOffsetTicks(),0,0).frostPotential();
        if(SurfaceFrostLifecycle.decide(true,frost)==SurfaceFrostLifecycle.Action.MELT
                &&level.getBlockState(pos).is(WorldgenContent.SURFACE_FROST))
            level.removeBlock(pos,false);
    }
}
