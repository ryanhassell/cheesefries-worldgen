package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.planet.SeaIce;

/** R482. Frost flowers: the feathery crystals that grow on new ice on a still, bitterly cold night. Where the air is far
 *  colder than the young ice under it, vapour off the ice's briny skin freezes straight out of the air onto every rough
 *  point of it, and by morning the ice is a meadow of white rosettes a few centimetres across, each one wicking brine up
 *  into itself. They grow on the sea's new ice in the leads and on a lake's fresh black ice, never on old ice, and the
 *  first sun takes them.
 *
 *  Nothing vanilla is honest for them: snow falls and lies in layers, and hoar frost (R210) is a skin on a cave's rock.
 *  So they are their own block, drawn as vanilla draws a scatter of small things over a surface -- pink petals' flower
 *  bed, one to four clumps in a block ({@link #FLOWERS}), turned by {@link #FACING} -- as flat rosettes of crystal lying on the
 *  ice on short stalks.
 *
 *  THEY ARE A NIGHT'S GROWTH ({@link SeaIce#frostNight}, {@link SeaIce#thaws}). A random tick on the ice itself starts them
 *  (IceFrostFlowerMixin, {@link #tryForm}) where the night is clear and cold and the ice is fresh; a random tick on a clump
 *  in the same weather fills its block out; and in daylight, or warmth, or by a lamp, it melts away a clump at a time
 *  over the morning. No collision, gone at a touch, and only silk touch keeps one. */
public final class FrostFlowerBlock extends Block {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty FLOWERS=BlockStateProperties.FLOWER_AMOUNT;
    /** Rosettes lying on the ice a few texels up on their stalks, as pink petals do. */
    private static final VoxelShape SHAPE=Block.column(16.0,0.0,3.0);

    public FrostFlowerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(FLOWERS,1));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FACING,FLOWERS);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}

    /** Ice with a face to grow on. */
    static boolean ice(BlockState state,LevelReader level,BlockPos pos) {
        return state.is(BlockTags.ICE)&&state.isFaceSturdy(level,pos,Direction.UP);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return ice(level.getBlockState(pos.below()),level,pos.below());
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
    /** Placed one clump at a time, as petals are: another on a block of them adds a clump. */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var here=context.getLevel().getBlockState(context.getClickedPos());
        if(here.is(this)) return here.setValue(FLOWERS,Math.min(4,here.getValue(FLOWERS)+1));
        return defaultBlockState().setValue(FACING,context.getHorizontalDirection().getOpposite());
    }
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return !context.isSecondaryUseActive()&&context.getItemInHand().is(asItem())&&state.getValue(FLOWERS)<4||super.canBeReplaced(state,context);
    }

    /** What a random tick does: in the thaw -- daylight on it, warm air, a lamp -- one clump melts, and the last clump
     *  takes the block; on a frost night over fresh ice, one more clump grows, up to four. */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var biome=level.getBiome(pos).value();
        boolean day=level.isBrightOutside()&&level.canSeeSky(pos);
        boolean warm=biome.warmEnoughToRain(pos,level.getSeaLevel());
        if(SeaIce.thaws(day,warm,level.getBrightness(LightLayer.BLOCK,pos))) {
            if(random.nextInt(SeaIce.MELT_ODDS)!=0) return;
            int n=state.getValue(FLOWERS);
            if(n>1) level.setBlock(pos,state.setValue(FLOWERS,n-1),Block.UPDATE_CLIENTS);
            else level.removeBlock(pos,false);
            return;
        }
        if(state.getValue(FLOWERS)<4&&SeaIce.frostNight(level.isDarkOutside(),PlanetGlobalWeather.precipitatingOver(level,pos),level.canSeeSky(pos),!warm)
                &&random.nextInt(SeaIce.GROW_ODDS)==0)
            level.setBlock(pos,state.setValue(FLOWERS,state.getValue(FLOWERS)+1),Block.UPDATE_CLIENTS);
    }

    /** From a random tick on a block of ice (IceFrostFlowerMixin): on a frost night, over ice that is FRESH -- floating
     *  on its own water, with open water or a lead near it ({@link SeaIce#lead}) -- a clump may start on it. Cheap
     *  before anything is read: the clock, the weather and one roll come first, and only then the few blocks round it. */
    public static void tryForm(BlockState ice,ServerLevel level,BlockPos pos,RandomSource random) {
        if(!level.isDarkOutside()||random.nextInt(SeaIce.FORM_ODDS)!=0) return;
        if(PlanetGlobalWeather.precipitatingOver(level,pos)) return;
        var above=pos.above();
        if(!level.getBlockState(above).isAir()||!level.canSeeSky(above)) return;
        if(level.getBiome(above).value().warmEnoughToRain(above,level.getSeaLevel())) return;
        if(!ice.isFaceSturdy(level,pos,Direction.UP)||!level.getFluidState(pos.below()).is(net.minecraft.tags.FluidTags.WATER)) return;
        SeaIce.Water open=(x,y,z)->{
            var at=new BlockPos(x,y,z);
            return level.isLoaded(at)&&level.getFluidState(at).is(net.minecraft.tags.FluidTags.WATER)&&level.getBlockState(at.above()).isAir();
        };
        // The sea's young ice is at its leads; a lake's is also its middle, the last of it to freeze.
        double fresh=pos.getY()==level.getSeaLevel()?SeaIce.lead(pos.getX(),pos.getY(),pos.getZ(),open)
                :SeaIce.lakeFreshness(pos.getX(),pos.getY(),pos.getZ(),open,(x,y,z)->{
                    var at=new BlockPos(x,y,z);
                    if(!level.isLoaded(at)) return true;
                    var b=level.getBlockState(at);
                    return b.is(net.minecraft.world.level.block.Blocks.ICE)||b.is(net.minecraft.world.level.block.Blocks.WATER);
                });
        if(random.nextDouble()>=fresh) return;
        level.setBlock(above,DryColdContent.FROST_FLOWER.defaultBlockState().setValue(FACING,Direction.Plane.HORIZONTAL.getRandomDirection(random)),
                Block.UPDATE_ALL);
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));}
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {return state.rotate(mirror.getRotation(state.getValue(FACING)));}
}
