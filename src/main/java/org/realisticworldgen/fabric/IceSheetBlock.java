package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * A one-to-sixteen sixteenth layered ice sheet. Weather marks its bounded natural sheets explicitly; placing another
 * sheet always clears that provenance, so thaw services cannot melt a player's edit.
 */
public final class IceSheetBlock extends Block {
    public static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"ice_sheet");
    public static final ResourceKey<Block> KEY=ResourceKey.create(Registries.BLOCK,ID);
    public static final IntegerProperty LAYERS=IntegerProperty.create("layers",1,16);
    public static final BooleanProperty NATURAL=BooleanProperty.create("natural");
    public static final int NATURAL_CAP=8;
    private static final VoxelShape[] SHAPES=Block.boxes(16,layers->Block.column(16,0,layers));

    public IceSheetBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LAYERS,1).setValue(NATURAL,false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(LAYERS,NATURAL);
    }

    public static boolean isIceSheet(BlockState state) {return state.getBlock() instanceof IceSheetBlock;}
    public static int layers(BlockState state) {return isIceSheet(state)?state.getValue(LAYERS):0;}
    public static boolean natural(BlockState state) {return isIceSheet(state)&&state.getValue(NATURAL);}
    /** Visible ice volume in sixteenths for bare sheets and the lower half of frozen preserved vegetation. */
    public static int visibleLayers(BlockState state) {
        if(isIceSheet(state)) return state.getValue(LAYERS);
        return PuddleloggedVegetationBlock.isFrozen(state)
                &&state.getValue(PuddleloggedVegetationBlock.HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                ?PuddleloggedVegetationBlock.iceLayers(state):0;
    }
    public static VoxelShape volume(int layers) {return SHAPES[Math.clamp(layers,1,16)];}

    /** Absolute, loaded-only weather update. Player-owned sheets are never adopted or changed. */
    public static boolean placeOrSetNatural(ServerLevel level,BlockPos pos,int targetLayers,int flags) {
        if(targetLayers<1||targetLayers>NATURAL_CAP||!level.hasChunkAt(pos)) return false;
        BlockState current=level.getBlockState(pos);
        IceSheetBlock block=registered(level);
        if(block==null) return false;
        if(isIceSheet(current)) {
            if(!natural(current)) return false;
            BlockState target=current.setValue(LAYERS,targetLayers);
            return current==target||level.setBlock(pos,target,flags);
        }
        if(!(current.getBlock() instanceof RainPuddleBlock)) return false;
        return level.setBlock(pos,block.defaultBlockState().setValue(LAYERS,targetLayers).setValue(NATURAL,true),flags);
    }

    /** Returns an intact weather-owned sheet to a shallow puddle. */
    public static boolean thawNaturalToPuddle(ServerLevel level,BlockPos pos,int flags) {
        if(!level.hasChunkAt(pos)) return false;
        BlockState current=level.getBlockState(pos);
        if(!natural(current)) return false;
        Block puddle=level.registryAccess().lookupOrThrow(Registries.BLOCK).getOptional(RainPuddleBlock.KEY).orElse(null);
        return puddle instanceof RainPuddleBlock&&level.setBlock(pos,puddle.defaultBlockState(),flags);
    }

    private static IceSheetBlock registered(ServerLevel level) {
        Registry<Block> blocks=level.registryAccess().lookupOrThrow(Registries.BLOCK);
        Block registered=blocks.getOptional(KEY).orElse(null);
        return registered instanceof IceSheetBlock sheet?sheet:null;
    }

    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState existing=context.getLevel().getBlockState(context.getClickedPos());
        if(isIceSheet(existing))
            return existing.setValue(LAYERS,Math.min(16,existing.getValue(LAYERS)+1)).setValue(NATURAL,false);
        return defaultBlockState();
    }

    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().is(asItem())&&state.getValue(LAYERS)<16;
    }

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return volume(state.getValue(LAYERS));
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return volume(state.getValue(LAYERS));
    }
    @Override protected VoxelShape getBlockSupportShape(BlockState state,BlockGetter level,BlockPos pos) {
        return volume(state.getValue(LAYERS));
    }
    @Override protected boolean useShapeForLightOcclusion(BlockState state) {return true;}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}
    @Override protected boolean skipRendering(BlockState state,BlockState neighbor,Direction direction) {
        return direction.getAxis().isHorizontal()&&visibleLayers(neighbor)>=state.getValue(LAYERS)
                ||super.skipRendering(state,neighbor,direction);
    }

    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        BlockPos belowPos=pos.below();
        BlockState below=level.getBlockState(belowPos);
        return below.isFaceSturdy(level,belowPos,Direction.UP)
                ||WeatherLoggedCoverAccess.supportsAbove(level,belowPos)
                ||isIceSheet(below)&&layers(below)==16
                ||PuddleloggedVegetationBlock.supportsIceAbove(level,belowPos,below);
    }

    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
}
