package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R310, R302, R225. SPENT SALMON: what the run leaves on the banks.
 *
 *  R310 ends its sentence with the thing a player actually finds -- "spawn there and die, LEAVING THE BANKS
 *  LITTERED" -- and that is a block or it is nothing. A player who walks a headwater a week after the run is over must
 *  be able to see that it happened, without a single fish still alive to watch, and must be able to pick the fish up:
 *  spent salmon are the reason a run is "the easiest food in the game" for the days after it as well as during it.
 *
 *  So this is litter in exactly the sense {@link SeaShellsBlock} is: one to four bodies on the ground, no collision, a
 *  step over rather than a step up, instantly broken, dropping what it holds. It waterlogs, because a good many of them
 *  end up in the shallows at the edge of the gravel rather than on dry stones.
 *
 *  It ROTS. A bed of spent fish left alone thins out over a few days and goes -- that is the other half of an event
 *  with an end, and without it a river that has run for three autumns is paved with fish. The scavengers do not eat off
 *  a heap -- since R311 was cut back to dropped meat they go to meat ITEMS, and a bear's catch drops its salmon as one
 *  -- so a heap thins by the rot alone, or by a player taking it. */
public final class SpentSalmonBlock extends Block implements SimpleWaterloggedBlock {
    /** One to four bodies in a heap. Four is what a good gravel bar looks like at the end of a run. */
    public static final int MAX=4;
    public static final IntegerProperty FISH=IntegerProperty.create("fish",1,MAX);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    /** Flat: a fish on its side is one texel of ground, and two of them do not make a step. */
    private static final VoxelShape[] SHAPES={Block.column(16,0,1),Block.column(16,0,2),Block.column(16,0,2),Block.column(16,0,3)};
    /** One random tick in this many takes one body off a heap. At vanilla's random tick rate that is a bank that is
     *  bare again a few days after the run, which is what a bank does. */
    public static final int ROT_ODDS=3;

    public SpentSalmonBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FISH,1).setValue(WATERLOGGED,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FISH,WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(FISH)-1];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return net.minecraft.world.phys.shapes.Shapes.empty();
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    /** A fish laid on fish deepens the heap, the way a shell laid on shells does. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().is(asItem())&&state.getValue(FISH)<MAX||super.canBeReplaced(state,context);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var existing=context.getLevel().getBlockState(context.getClickedPos());
        if(existing.is(this)) return existing.setValue(FISH,Math.min(MAX,existing.getValue(FISH)+1));
        var fluid=context.getLevel().getFluidState(context.getClickedPos());
        return defaultBlockState().setValue(WATERLOGGED,fluid.isSourceOfType(Fluids.WATER));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(!state.canSurvive(level,pos)) return Blocks.AIR.defaultBlockState();
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}

    /** R378. THE FLIES. What a bank of dead fish looks like from across the river.
     *
     *  A heap of dead fish is not a behaviour, but it is the mark a behaviour left, and R378's point is that the mark has to be
     *  readable from further off than the block's own texture is: a grey smudge on a gravel bar at forty blocks is
     *  nothing, and a grey smudge with flies over it is a kill. So a fly or two hangs over a heap, more over a big
     *  one, and only where a fly would be -- open air over the fish, and never in the cold, where nothing is flying
     *  and nothing is rotting either.
     *
     *  It is drawn here rather than by the atmosphere lane's own framework because {@code animateTick} is already
     *  walking the blocks near the player for every other block in the game: a heap costs nothing until a player
     *  is on the bank, and nothing at all when it is under water, where R229's fly removes itself on the first tick. */
    @Override public void animateTick(BlockState state,net.minecraft.world.level.Level level,BlockPos pos,RandomSource random) {
        if(state.getValue(WATERLOGGED)||random.nextInt(6)!=0) return;
        if(level.getBiome(pos).value().coldEnoughToSnow(pos,level.getSeaLevel())) return;
        if(random.nextInt(MAX)>=state.getValue(FISH)) return;
        level.addParticle(WorldgenContent.ALKALI_FLY,pos.getX()+random.nextDouble(),
                pos.getY()+.18+random.nextDouble()*.35,pos.getZ()+random.nextDouble(),0,0,0);
    }

    /** The rot. Random-ticked so it costs nothing at all until a player is standing on the bank. */
    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}
    @Override protected void randomTick(BlockState state,net.minecraft.server.level.ServerLevel level,BlockPos pos,RandomSource random) {
        if(random.nextInt(ROT_ODDS)!=0) return;
        int fish=state.getValue(FISH);
        if(fish<=1) {
            level.setBlock(pos,state.getValue(WATERLOGGED)
                    ?Blocks.WATER.defaultBlockState():Blocks.AIR.defaultBlockState(),3);
            feedTheBank(level,pos,random);
        }
        else level.setBlock(pos,state.setValue(FISH,fish-1),3);
    }

    /** R397, R311, R302. IT FEEDS THE BANK, and that is not a figure of speech.
     *
     *  A salmon run is the one place on earth where the sea fertilises a forest: the fish are grown in the ocean, they
     *  die a hundred miles up a river, and the nitrogen in them ends up in the trees along it -- which is why the
     *  biggest spruce on a coastal river stand where the bears carry the fish. R397 asks that what is left of the fish
     *  goes somewhere and feeds the bank, so when the last body of a heap finally rots away the ground under it has a
     *  chance of becoming RICH EARTH.
     *
     *  {@link RichEarthBlock} already exists and is already the mod's one answer for "ground an animal made" (R274's
     *  termite apron, R321's beetle burial). R302 says a meeting between two of this mod's animals is written ONCE, so
     *  a river bank is the same soil a mound's apron is and a player learns one thing about this world's ground rather
     *  than three. It is SLOW and it is not every body: a bank that has taken a run for years is patched with it, and
     *  one that has taken a single fish is not. */
    static final int FEEDS_ODDS=4;
    private static void feedTheBank(ServerLevel level,BlockPos pos,RandomSource random) {
        if(random.nextInt(FEEDS_ODDS)!=0) return;
        var under=pos.below();
        if(!Redds.feedsBank(level.getBlockState(under))) return;
        level.setBlock(under,WorldgenContent.RICH_EARTH.defaultBlockState(),3);
    }
}
