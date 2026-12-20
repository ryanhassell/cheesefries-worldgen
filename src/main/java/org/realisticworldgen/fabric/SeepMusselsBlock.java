package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** R217. Seep mussels: the bed of cold-seep mussels (Bathymodiolus childressi) packed round the shore of a brine pool, where
 *  the brine's dissolved methane feeds the bacteria living in their gills. They ring the Gulf of Mexico's NR1 pool as a band
 *  a few metres wide right at the brine's edge, and nothing vanilla is them: a nautilus shell is one loose shell, coral grows
 *  on a warm reef, and the mangrove oysters of a bay are another animal on another shore. So a bed is its own block, a layer
 *  of shells two pixels deep lying on the ground like a carpet, waterlogged because it lives in the sea. Soft to break, it
 *  gives itself back, and it sounds like the shelly coral it is closest to. */
public final class SeepMusselsBlock extends CarpetBlock implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    private static final VoxelShape SHAPE=Block.box(0,0,0,16,2,16);

    public SeepMusselsBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(WATERLOGGED,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var state=super.getStateForPlacement(context);
        return state==null?null:state.setValue(WATERLOGGED,context.getLevel().getFluidState(context.getClickedPos()).isSourceOfType(Fluids.WATER));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbourState,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        // A carpet with nothing under it goes to air; a heap of mussels in the sea leaves the sea it lay in, not a hole of
        // air for the water round it to run into.
        var shaped=super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbourState,random);
        return shaped.isAir()&&state.getValue(WATERLOGGED)?net.minecraft.world.level.block.Blocks.WATER.defaultBlockState():shaped;
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
}
