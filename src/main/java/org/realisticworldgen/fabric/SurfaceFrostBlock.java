package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.SurfaceFrostLifecycle;

/** Weather owns ordinary frost, including existing saves without the preserved flag. */
public final class SurfaceFrostBlock extends MultifaceBlock {
    static final BooleanProperty PRESERVED=BooleanProperty.create("preserved");

    public SurfaceFrostBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(PRESERVED,false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PRESERVED);
    }

    static boolean weatherOwned(BlockState state) {
        return state.getBlock() instanceof SurfaceFrostBlock&&!state.getValue(PRESERVED);
    }

    @Override protected boolean isRandomlyTicking(BlockState state) {
        return !state.getValue(PRESERVED)&&super.isRandomlyTicking(state);
    }

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(!weatherOwned(state))return;
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        var clock=WeatherClockService.observe(level);
        double frost=SurfaceDewEffects.condensation(generator.model(),pos.getX()+.5,pos.getZ()+.5,clock,
                AtmosphereService.calendar(level,clock),0,0,null).frostPotential();
        if(SurfaceFrostLifecycle.decide(true,frost)==SurfaceFrostLifecycle.Action.MELT
                &&weatherOwned(level.getBlockState(pos)))
            level.removeBlock(pos,false);
    }
}
