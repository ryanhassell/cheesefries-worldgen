package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R304, R302, R225. CLAW MARKS: the rakes a bear leaves down a trunk it keeps coming back to.
 *
 *  This block exists because of the second half of R304's sentence rather than the first: "it rakes claw marks down a
 *  tree at the edge of its range AND RETURNS TO THE SAME TREE." A scratch is a texture; a MARKED TREE is a landmark. A
 *  player who finds one has found the edge of a bear's range, knows a bear comes back to it, and can go and wait.
 *
 *  It is a thin plate on the SIDE of a trunk rather than a variant of every log in the game, which is the only way this
 *  can work: the world has a dozen woods and other mods add more, and a bear marks whichever one is there. So the marks
 *  are their own block, they hang on the face they were cut into, and they fall off if the trunk is taken away.
 *
 *  They DEEPEN. A tree marked once carries a light set of rakes and one marked over years carries deep ones -- the
 *  {@link #MARKS} level -- so an old bear's tree looks like an old bear's tree. Nothing ever removes them except a
 *  player or the loss of the trunk: this is the mark an animal leaves on a world, and it is meant to outlast it. */
public final class ClawMarksBlock extends Block {
    /** Which way the marked face looks: out of the trunk, toward where the bear stood. */
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    /** How deep the rakes are, one to three. */
    public static final int MOST=3;
    public static final IntegerProperty MARKS=IntegerProperty.create("marks",1,MOST);

    /** One texel proud of the trunk on each of the four faces. Thin: it is a scar, not a shelf. */
    private static final VoxelShape NORTH=Block.box(0,0,15,16,16,16),SOUTH=Block.box(0,0,0,16,16,1),
            WEST=Block.box(15,0,0,16,16,16),EAST=Block.box(0,0,0,1,16,16);

    public ClawMarksBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(MARKS,1));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FACING,MARKS);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return switch(state.getValue(FACING)) {case SOUTH->SOUTH;case WEST->WEST;case EAST->EAST;default->NORTH;};
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return net.minecraft.world.phys.shapes.Shapes.empty();
    }
    /** It hangs on the trunk it was cut into: take the log and the marks go with it. */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var behind=pos.relative(state.getValue(FACING).getOpposite());
        return level.getBlockState(behind).is(BlockTags.LOGS);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,net.minecraft.world.level.ScheduledTickAccess ticks,
                                               BlockPos pos,Direction direction,BlockPos neighbourPos,BlockState neighbour,
                                               net.minecraft.util.RandomSource random) {
        return state.canSurvive(level,pos)?state:net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}

    /** The state a bear leaves on a face it has just worked, deepening what was already there. */
    public static BlockState deepen(BlockState existing,BlockState fresh,Direction facing) {
        if(existing.getBlock() instanceof ClawMarksBlock)
            return existing.setValue(MARKS,Math.min(MOST,existing.getValue(MARKS)+1));
        return fresh.setValue(FACING,facing).setValue(MARKS,1);
    }
}
