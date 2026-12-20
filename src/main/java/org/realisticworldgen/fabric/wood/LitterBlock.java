package org.realisticworldgen.fabric.wood;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R302, R306, R307. WHAT AN ANIMAL'S WORK LEAVES ON THE GROUND: a thin layer that thickens each time the work is done in
 *  the same place.
 *
 *  R302 says an animal's work must be "left at block scale ... so a player who never watches the animal still finds what it
 *  did", and names "chips" and "stripped cones" among the things the world should carry. Two blocks here are the same
 *  thing with different stuff in them:
 *
 *  <ul>
 *  <li>WOOD CHIPS, at the foot of a trunk a woodpecker has worked (R307): chipped bark and heartwood, lying where it fell.
 *      A player who finds a litter of chips under a tree has found a woodpecker's tree without ever seeing the bird, and a
 *      thick one says it has been at it for a long time.</li>
 *  <li>A CONE MIDDEN, beside a stump a squirrel feeds on (R306): the stripped scales and cores of every cone it has eaten
 *      there. It is what "marks the stump as used", and it grows with use.</li>
 *  </ul>
 *
 *  Layers and not a single block, because a mark that did not accumulate would say THAT an animal had been here and not
 *  HOW MUCH, and how much is the whole of what a midden or a pile of chips means. The litter does not stop anything and
 *  is gone the moment a block is placed in it, as leaf litter is. */
public class LitterBlock extends Block {
    public static final int MOST=3;
    public static final IntegerProperty LAYERS=IntegerProperty.create("layers",1,MOST);
    private static final VoxelShape[] SHAPES={Block.box(0,0,0,16,1,16),Block.box(0,0,0,16,2,16),Block.box(0,0,0,16,3,16)};

    public LitterBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LAYERS,1));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(LAYERS);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(LAYERS)-1];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        // A player adding more litter by hand thickens it; anything else simply goes in its place.
        return !context.getItemInHand().is(asItem())||state.getValue(LAYERS)>=MOST;
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var here=context.getLevel().getBlockState(context.getClickedPos());
        if(here.is(this)) return here.setValue(LAYERS,Math.min(MOST,here.getValue(LAYERS)+1));
        return defaultBlockState();
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return state.canSurvive(level,pos)?state:Blocks.AIR.defaultBlockState();
    }

    /** Put one more layer of this litter down at a place, or start it there. Only on open ground a layer can lie on: an
     *  animal never buries a flower or a sapling under its leavings. Returns whether anything was laid. */
    public static boolean add(ServerLevel level,BlockPos pos,LitterBlock litter) {
        var here=level.getBlockState(pos);
        if(here.is(litter)) {
            int layers=here.getValue(LAYERS);
            if(layers>=MOST) return false;
            level.setBlock(pos,here.setValue(LAYERS,layers+1),3);
            return true;
        }
        if(!here.isAir()) return false;
        var fresh=litter.defaultBlockState();
        if(!fresh.canSurvive(level,pos)) return false;
        level.setBlock(pos,fresh,3);
        MaterialSounds.get(level,BlockSoundSets.AZALEA_LEAVES).placeSound().ifPresent(sound->
                level.playSound(null,pos,sound,SoundSource.BLOCKS,.3F,1.4F));
        return true;
    }
    /** The ground under a place in the air beside a trunk: the open block that lies on the first solid ground below it,
     *  which is where what falls off the trunk comes to rest. Null if something that is not air is in the way, or the
     *  drop is further than a trunk is tall. */
    public static BlockPos foot(LevelReader level,BlockPos from) {
        var cursor=from.mutable();
        for(int k=0;k<24;k++) {
            var here=level.getBlockState(cursor);
            if(!here.isAir()&&!(here.getBlock() instanceof LitterBlock)) return null;
            var below=cursor.below();
            if(level.getBlockState(below).isFaceSturdy(level,below,Direction.UP)) return cursor.immutable();
            cursor.move(Direction.DOWN);
        }
        return null;
    }
}
