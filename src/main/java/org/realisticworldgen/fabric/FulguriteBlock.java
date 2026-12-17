package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/** R479. A fulgurite: sand fused to glass where a lightning bolt went into it. The current follows the damp and the grain down
 *  through the sand, melting a skin round itself at some 1,800 degrees and leaving a hollow branching tube of glass a finger thick,
 *  crusted outside with the half-melted grains and glassy smooth within. It is not a post standing in the dune but a PATH: a root-like
 *  tube that runs down from the strike and forks, mostly buried, and found by digging when the wind has bared a limb.
 *
 *  So it is a CONNECTING TUBE, as a chorus plant is: a thin core, and an arm toward each neighbouring fulgurite
 *  ({@link #PROPERTY_BY_DIRECTION}, six booleans, 64 states). Tubes beside one another join into branching arcs
 *  ({@link org.realisticworldgen.planet.Fulgurites} lays them as paths), a block with one arm is a short stub whose far end is
 *  open and ragged, and a lone block is a knuckle. A player breaks a network one block at a time, and the arms on either side
 *  of the break let go.
 *
 *  Nothing vanilla is honest for it. Glass is a pane made in a furnace; pointed dripstone has the form but is calcite grown drip
 *  by drip over centuries; a chorus plant is a plant. Glass, so it is fragile, rings as glass when it breaks, and drops itself,
 *  a find to carry home. It needs no support: it was fused inside the sand, and stays when the sand goes. */
public final class FulguriteBlock extends Block {
    public static final BooleanProperty NORTH=BlockStateProperties.NORTH,EAST=BlockStateProperties.EAST,SOUTH=BlockStateProperties.SOUTH,
            WEST=BlockStateProperties.WEST,UP=BlockStateProperties.UP,DOWN=BlockStateProperties.DOWN;
    public static final Map<Direction,BooleanProperty> PROPERTY_BY_DIRECTION=Map.of(Direction.NORTH,NORTH,Direction.EAST,EAST,
            Direction.SOUTH,SOUTH,Direction.WEST,WEST,Direction.UP,UP,Direction.DOWN,DOWN);
    /** The tube's core, a finger thick, and an arm from it to the face of the block in each direction. */
    private static final VoxelShape CORE=Block.box(5,5,5,11,11,11);
    private static final VoxelShape[] ARMS={
            Block.box(5,5,0,11,11,5),Block.box(11,5,5,16,11,11),Block.box(5,5,11,11,11,16),Block.box(0,5,5,5,11,11),
            Block.box(5,11,5,11,16,11),Block.box(5,0,5,11,5,11)};
    private static final Direction[] ORDER={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST,Direction.UP,Direction.DOWN};
    private final VoxelShape[] shapes=new VoxelShape[64];

    public FulguriteBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(NORTH,false).setValue(EAST,false).setValue(SOUTH,false)
                .setValue(WEST,false).setValue(UP,false).setValue(DOWN,false));
        for(var state:stateDefinition.getPossibleStates()) shapes[index(state)]=shape(state);
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(NORTH,EAST,SOUTH,WEST,UP,DOWN);}

    private static int index(BlockState state) {
        int i=0;
        for(int d=0;d<6;d++) if(state.getValue(PROPERTY_BY_DIRECTION.get(ORDER[d]))) i|=1<<d;
        return i;
    }
    private static VoxelShape shape(BlockState state) {
        VoxelShape out=CORE;
        for(int d=0;d<6;d++) if(state.getValue(PROPERTY_BY_DIRECTION.get(ORDER[d]))) out=Shapes.or(out,ARMS[d]);
        return out;
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return shapes[index(state)];}

    /** Whether a neighbouring block is a tube this one joins. */
    static boolean joins(BlockState neighbour) {return neighbour.getBlock() instanceof FulguriteBlock;}
    /** The state with an arm toward every neighbour that is a fulgurite, as the world has them. */
    public BlockState connected(BlockGetter level,BlockPos pos) {
        var state=defaultBlockState();
        for(var d:ORDER) state=state.setValue(PROPERTY_BY_DIRECTION.get(d),joins(level.getBlockState(pos.relative(d))));
        return state;
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {return connected(context.getLevel(),context.getClickedPos());}
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return state.setValue(PROPERTY_BY_DIRECTION.get(direction),joins(neighbour));
    }
    /** Sand, as the mod's sands and vanilla's are tagged: the ground a tube is fused in. */
    public static boolean sand(BlockState state) {return state.is(BlockTags.SAND);}
}
