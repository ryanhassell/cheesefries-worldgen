package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R392. The rootstock: the swollen woody base — a lignotuber — that a sprouting fynbos shrub comes back from after a
 *  fire, and half of R392's "regenerates from rootstock and from fire-opened seed".
 *
 *  Decoration lays rootstocks in young stands as the physical record of their modeled history. The retired runtime fire
 *  also left them, so old saved worlds may contain the same blocks; no runtime tick now creates or spreads a burn.
 *
 *  {@link FynbosCycle#rootstock} is the coming back. A random tick puts an erica on top of the burl, at age 0, and the burl
 *  stays: a sprouting shrub has a woody knuckle at its foot for the rest of its life, and a player who looks at the
 *  bottom of a bush in a ten-year-old stand will find one there. That is why this block is a low one rather than a
 *  plant — it is the part of the plant that is not going anywhere. */
public final class FynbosRootstockBlock extends Block {
    /** Five sixteenths tall: a knuckle a player steps over, not a stump they walk round. */
    private static final VoxelShape SHAPE=Block.column(12,0,5);

    public FynbosRootstockBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(EricaBlock.KIND,0));
    }
    /** Which heath the burl is the root of. It is the same plant the fire burnt the top off, so it comes back as the same
     *  heath: a red fire heath burns to a burl that puts up a red fire heath, and the species mosaic survives the fire. */
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(EricaBlock.KIND);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return FynbosPlantBlock.roots(level.getBlockState(pos.below()));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    /** A scheduled tick from an old saved burn is deliberately inert; rootstock regrowth remains a random-tick job. */
    @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
    }

    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var ground=FynbosCycle.level(level);
        if(ground!=null) FynbosCycle.rootstock(ground,pos,random);
    }
}
