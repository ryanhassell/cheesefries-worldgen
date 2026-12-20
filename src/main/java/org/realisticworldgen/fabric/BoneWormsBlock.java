package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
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

/** R319, R225. BONE WORMS -- Osedax, the "bone-eating snot flower" -- and they are the literal answer to R319's
 *  "a bone field with its own life on it that exists nowhere else."
 *
 *  This is a real animal and a genuinely strange one: it has no mouth and no gut, it bores into whale bone with an
 *  acid-secreting root, and what a diver sees is a carpet of small red feathery plumes standing off a rib. Nothing
 *  vanilla is it, and nothing else in this mod is it either -- a tube worm belongs to a hydrothermal vent, a sea pickle
 *  is a tunicate in warm shallow water, coral is a reef.
 *
 *  <h2>It exists nowhere else, and that is enforced rather than promised</h2>
 *  {@link #canSurvive} is the whole of it: bone worms stand on {@link WhaleFallBlocks#WHALE_BONE} and on nothing else,
 *  anywhere, ever. A player who takes one home and puts it on stone watches it break instantly. So the block IS the
 *  place -- you cannot have bone worms without having a whale fall -- which is what makes finding a bone field worth
 *  something and is a stronger statement than any spawn rule.
 *
 *  The plumes stand two thirds of a block, waterlogged because they live in the sea, no collision because a plume is
 *  not a wall, and they give a very little light -- the same low glow the fall itself has, for the same reason: at
 *  forty metres there is none, and a bone field a player swims past in the dark is not findable. */
public final class BoneWormsBlock extends Block implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    private static final VoxelShape SHAPE=Block.box(2,0,2,14,11,14);

    public BoneWormsBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(WATERLOGGED,true));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}

    /** ON WHALE BONE AND NOWHERE ELSE. One block read, and it is the whole of R319's "exists nowhere else". */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return level.getBlockState(pos.below()).getBlock() instanceof WhaleBoneBlock;
    }
    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(WATERLOGGED,
                context.getLevel().getFluidState(context.getClickedPos()).isSourceOfType(Fluids.WATER));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbourState,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        // A tuft whose bone is gone leaves the sea it stood in, not a hole of air in it for the water round it to run into.
        if(direction==Direction.DOWN&&!canSurvive(state,level,pos))
            return (state.getValue(WATERLOGGED)?net.minecraft.world.level.block.Blocks.WATER:net.minecraft.world.level.block.Blocks.AIR).defaultBlockState();
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbourState,random);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    /** The plumes wave. A worm's crown is a gill and it moves in the water all the time, so a still one would read as
     *  a plastic flower: a speck drifts off a crown now and then, client side and near a player. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(random.nextInt(8)!=0||!state.getValue(WATERLOGGED)) return;
        level.addParticle(net.minecraft.core.particles.ParticleTypes.BUBBLE,
                pos.getX()+.2+random.nextDouble()*.6,pos.getY()+.6,pos.getZ()+.2+random.nextDouble()*.6,
                0,.01,0);
    }
}
