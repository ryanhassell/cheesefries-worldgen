package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Optional;

/**
 * A non-fluid 1/16-block rain puddle and the exact vanilla plant it temporarily covers.
 *
 * <p>Original identity is in the block state, while the puddle saved-data ledger remains only an anchor and deadline.
 * Capturing then placing rechecks the exact interned vanilla states, so an edit between surface scan and mutation wins.
 * Tall plants use the same known-shape two-write transaction as snowlogged vegetation.</p>
 */
public final class PuddleloggedVegetationBlock extends Block {
    public static final Identifier ID=Identifier.fromNamespaceAndPath("realistic_worldgen","puddlelogged_vegetation");
    public static final ResourceKey<Block> KEY=ResourceKey.create(Registries.BLOCK,ID);
    public static final EnumProperty<SnowloggedVegetationBlock.Original> ORIGINAL=SnowloggedVegetationBlock.ORIGINAL;
    public static final EnumProperty<DoubleBlockHalf> HALF=SnowloggedVegetationBlock.HALF;
    public static final BooleanProperty FROZEN=BooleanProperty.create("frozen");
    public static final IntegerProperty ICE_LAYERS=IntegerProperty.create("ice_layers",1,16);
    public static final BooleanProperty NATURAL=IceSheetBlock.NATURAL;
    private static final VoxelShape PUDDLE_SHAPE=Block.column(16,0,1);

    public PuddleloggedVegetationBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(ORIGINAL,SnowloggedVegetationBlock.Original.SHORT_GRASS)
                .setValue(HALF,DoubleBlockHalf.LOWER).setValue(FROZEN,false).setValue(ICE_LAYERS,1)
                .setValue(NATURAL,false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(ORIGINAL,HALF,FROZEN,ICE_LAYERS,NATURAL);
    }

    public static boolean isPuddlelogged(BlockState state) {return state.getBlock() instanceof PuddleloggedVegetationBlock;}
    public static boolean isFrozen(BlockState state) {return isPuddlelogged(state)&&state.getValue(FROZEN);}
    public static int iceLayers(BlockState state) {return isFrozen(state)?state.getValue(ICE_LAYERS):0;}
    public static boolean natural(BlockState state) {return isFrozen(state)&&state.getValue(NATURAL);}
    public static int iceStackOffset(BlockState state) {
        return isPuddlelogged(state)&&state.getValue(ORIGINAL).tall?2:1;
    }

    /** Returns the lower anchor for supported vanilla vegetation and this owned cover. */
    public static BlockPos anchor(BlockPos pos,BlockState state) {
        if(isPuddlelogged(state))
            return state.getValue(ORIGINAL).tall&&state.getValue(HALF)==DoubleBlockHalf.UPPER?pos.below():pos;
        SnowloggedVegetationBlock.Original original=SnowloggedVegetationBlock.Original.fromVanilla(state);
        return original!=null&&original.tall&&state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF)==DoubleBlockHalf.UPPER
                ?pos.below():pos;
    }

    /** Loaded-only exact state snapshot. Returns null for unsupported, edited, invalid, or unloaded vegetation. */
    public static Capture capture(ServerLevel level,BlockPos position) {
        if(!level.hasChunkAt(position)) return null;
        BlockState observed=level.getBlockState(position);
        BlockPos lowerPos=anchor(position,observed);
        if(!level.hasChunkAt(lowerPos)) return null;
        BlockState lower=level.getBlockState(lowerPos);
        SnowloggedVegetationBlock.Original original=SnowloggedVegetationBlock.Original.fromVanilla(lower);
        if(original==null||lower!=original.vanillaLower()||!lower.canSurvive(level,lowerPos)) return null;
        if(!original.tall) return new Capture(lowerPos.immutable(),lower,Optional.empty());
        BlockPos upperPos=lowerPos.above();
        if(!level.hasChunkAt(upperPos)) return null;
        BlockState upper=level.getBlockState(upperPos);
        if(!original.matchesVanillaPair(lower,upper)) return null;
        return new Capture(lowerPos.immutable(),lower,Optional.of(upper));
    }

    /** Places only if the exact captured vegetation still exists and all involved chunks remain loaded. */
    public static boolean place(ServerLevel level,Capture capture,int flags) {
        if(capture==null||!level.hasChunkAt(capture.lowerPos())) return false;
        BlockState lower=level.getBlockState(capture.lowerPos());
        if(lower!=capture.lower()) return false;
        SnowloggedVegetationBlock.Original original=SnowloggedVegetationBlock.Original.fromVanilla(lower);
        PuddleloggedVegetationBlock block=registered(level);
        if(original==null||block==null) return false;
        BlockState newLower=block.state(original,DoubleBlockHalf.LOWER);
        if(!original.tall) return capture.upper().isEmpty()&&setOne(level,capture.lowerPos(),newLower,flags);
        BlockPos upperPos=capture.lowerPos().above();
        if(!level.hasChunkAt(upperPos)||capture.upper().isEmpty()) return false;
        BlockState upper=level.getBlockState(upperPos);
        if(upper!=capture.upper().get()||!original.matchesVanillaPair(lower,upper)) return false;
        return setPair(level,capture.lowerPos(),lower,upper,newLower,
                block.state(original,DoubleBlockHalf.UPPER),flags);
    }

    /** Idempotent convenience form used by the puddle service. */
    public static boolean placeOrSet(ServerLevel level,BlockPos position,int flags) {
        if(!level.hasChunkAt(position)) return false;
        BlockState observed=level.getBlockState(position);
        if(isPuddlelogged(observed)) {
            BlockPos lowerPos=anchor(position,observed);
            if(!level.hasChunkAt(lowerPos)) return false;
            BlockState lower=level.getBlockState(lowerPos);
            if(lower.getValue(HALF)!=DoubleBlockHalf.LOWER) return false;
            if(!lower.getValue(ORIGINAL).tall) return true;
            BlockPos upperPos=lowerPos.above();
            return level.hasChunkAt(upperPos)&&intactTallPair(lower,level.getBlockState(upperPos));
        }
        Capture capture=capture(level,position);
        return capture!=null&&place(level,capture,flags);
    }

    /** Absolute, loaded-only weather freeze. Natural ice is capped at half a block and never adopts player ice. */
    public static boolean placeOrSetNaturalIce(ServerLevel level,BlockPos position,int targetLayers,int flags) {
        if(targetLayers<1||targetLayers>IceSheetBlock.NATURAL_CAP||!level.hasChunkAt(position)) return false;
        BlockState observed=level.getBlockState(position);
        if(!isPuddlelogged(observed)) return false;
        BlockPos lowerPos=anchor(position,observed);
        if(!level.hasChunkAt(lowerPos)) return false;
        BlockState lower=level.getBlockState(lowerPos);
        if(!isPuddlelogged(lower)||lower.getValue(HALF)!=DoubleBlockHalf.LOWER
                ||isFrozen(lower)&&!natural(lower)) return false;
        SnowloggedVegetationBlock.Original original=lower.getValue(ORIGINAL);
        BlockState newLower=iceState(lower,true,targetLayers,true);
        if(!original.tall) return setOne(level,lowerPos,newLower,flags);
        BlockPos upperPos=lowerPos.above();
        if(!level.hasChunkAt(upperPos)) return false;
        BlockState upper=level.getBlockState(upperPos);
        if(!intactTallPair(lower,upper)||isFrozen(upper)&&!natural(upper)) return false;
        return setPair(level,lowerPos,lower,upper,newLower,iceState(upper,true,targetLayers,true),flags);
    }

    /** Thaws only natural ice. A torn tall pair retires the remaining owned half without recreating a player-edited half. */
    public static boolean thawNaturalIceToPuddle(ServerLevel level,BlockPos position,int flags) {
        if(!level.hasChunkAt(position)) return false;
        BlockState observed=level.getBlockState(position);
        if(!natural(observed)) return false;
        BlockPos lowerPos=anchor(position,observed);
        if(!level.hasChunkAt(lowerPos)) return false;
        BlockState lower=level.getBlockState(lowerPos);
        PuddleloggedVegetationBlock block=registered(level);
        if(block==null) return false;
        if(observed.getValue(HALF)==DoubleBlockHalf.UPPER&&(!isPuddlelogged(lower)||!natural(lower)))
            return setOne(level,position,Blocks.AIR.defaultBlockState(),flags|Block.UPDATE_KNOWN_SHAPE);
        if(!natural(lower)||lower.getValue(HALF)!=DoubleBlockHalf.LOWER) return false;
        BlockState puddleLower=iceState(lower,false,1,false);
        SnowloggedVegetationBlock.Original original=lower.getValue(ORIGINAL);
        if(!original.tall) return setOne(level,lowerPos,puddleLower,flags);
        BlockPos upperPos=lowerPos.above();
        if(!level.hasChunkAt(upperPos)) return false;
        BlockState upper=level.getBlockState(upperPos);
        if(!intactTallPair(lower,upper))
            return setOne(level,lowerPos,Blocks.AIR.defaultBlockState(),flags|Block.UPDATE_KNOWN_SHAPE);
        return setPair(level,lowerPos,lower,upper,puddleLower,iceState(upper,false,1,false),flags);
    }

    /** Adds one player-owned layer to an intact frozen plant and clears natural provenance on both tall halves. */
    public static boolean placePlayerIceLayer(ServerLevel level,BlockPos position,int flags) {
        if(!level.hasChunkAt(position)) return false;
        BlockState observed=level.getBlockState(position);
        if(!isFrozen(observed)) return false;
        BlockPos lowerPos=anchor(position,observed);
        if(!level.hasChunkAt(lowerPos)) return false;
        BlockState lower=level.getBlockState(lowerPos);
        if(!isFrozen(lower)||lower.getValue(HALF)!=DoubleBlockHalf.LOWER||iceLayers(lower)>=16) return false;
        int next=iceLayers(lower)+1;
        BlockState newLower=iceState(lower,true,next,false);
        if(!level.isUnobstructed(newLower,lowerPos,CollisionContext.empty())) return false;
        if(!lower.getValue(ORIGINAL).tall) return setOne(level,lowerPos,newLower,flags);
        BlockPos upperPos=lowerPos.above();
        if(!level.hasChunkAt(upperPos)) return false;
        BlockState upper=level.getBlockState(upperPos);
        if(!intactTallPair(lower,upper)) return false;
        return setPair(level,lowerPos,lower,upper,newLower,iceState(upper,true,next,false),flags);
    }

    /** Restores an intact plant or retires only the remaining owned half after a player edit. */
    public static boolean restore(ServerLevel level,BlockPos position,int flags) {
        return restore(level,position,flags,false);
    }

    static boolean restoreNaturalIce(ServerLevel level,BlockPos position,int flags) {
        return restore(level,position,flags,true);
    }

    private static boolean restorable(BlockState state,boolean thaw) {
        return thaw?natural(state):isPuddlelogged(state)&&!isFrozen(state);
    }

    private static boolean restore(ServerLevel level,BlockPos position,int flags,boolean thaw) {
        if(!level.hasChunkAt(position)) return false;
        BlockState observed=level.getBlockState(position);
        if(!restorable(observed,thaw)) return false;
        BlockPos lowerPos=anchor(position,observed);
        if(!level.hasChunkAt(lowerPos)) return false;
        BlockState lower=level.getBlockState(lowerPos);
        PuddleloggedVegetationBlock block=registered(level);
        if(block==null) return false;
        if(observed.getBlock()==block&&observed.getValue(HALF)==DoubleBlockHalf.UPPER&&lower.getBlock()!=block)
            return setOne(level,position,Blocks.AIR.defaultBlockState(),flags|Block.UPDATE_KNOWN_SHAPE);
        if(lower.getBlock()!=block||lower.getValue(HALF)!=DoubleBlockHalf.LOWER) return false;
        if(!restorable(lower,thaw)) return false;
        SnowloggedVegetationBlock.Original original=lower.getValue(ORIGINAL);
        if(!original.tall) return setOne(level,lowerPos,original.vanillaLower(),flags);
        BlockPos upperPos=lowerPos.above();
        if(!level.hasChunkAt(upperPos)) return false;
        BlockState upper=level.getBlockState(upperPos);
        if(!intactTallPair(lower,upper))
            return setOne(level,lowerPos,Blocks.AIR.defaultBlockState(),flags|Block.UPDATE_KNOWN_SHAPE);
        return setPair(level,lowerPos,lower,upper,original.vanillaLower(),original.vanillaUpper(),flags);
    }

    public BlockState coveredState(BlockState vanilla) {
        SnowloggedVegetationBlock.Original original=SnowloggedVegetationBlock.Original.fromVanilla(vanilla);
        if(original==null) return null;
        DoubleBlockHalf half=original.tall?vanilla.getValue(HALF):DoubleBlockHalf.LOWER;
        return state(original,half);
    }

    public static BlockState restoredState(BlockState puddlelogged) {
        if(!isPuddlelogged(puddlelogged)) return null;
        SnowloggedVegetationBlock.Original original=puddlelogged.getValue(ORIGINAL);
        DoubleBlockHalf half=puddlelogged.getValue(HALF);
        if(!original.tall&&half==DoubleBlockHalf.UPPER) return null;
        return half==DoubleBlockHalf.UPPER?original.vanillaUpper():original.vanillaLower();
    }

    public static boolean intactTallPair(BlockState lower,BlockState upper) {
        return isPuddlelogged(lower)&&isPuddlelogged(upper)&&lower.getBlock()==upper.getBlock()
                &&lower.getValue(HALF)==DoubleBlockHalf.LOWER&&upper.getValue(HALF)==DoubleBlockHalf.UPPER
                &&lower.getValue(ORIGINAL).tall&&lower.getValue(ORIGINAL)==upper.getValue(ORIGINAL)
                &&lower.getValue(FROZEN)==upper.getValue(FROZEN)
                &&lower.getValue(ICE_LAYERS).equals(upper.getValue(ICE_LAYERS))
                &&lower.getValue(NATURAL)==upper.getValue(NATURAL);
    }

    /** Whether this lower/single state, or an intact tall upper, carries a full supporting ice block below its top. */
    public static boolean supportsIceAbove(LevelReader level,BlockPos pos,BlockState state) {
        if(!isFrozen(state)||iceLayers(state)!=16) return false;
        return state.getValue(HALF)==DoubleBlockHalf.LOWER&&!state.getValue(ORIGINAL).tall;
    }

    private BlockState state(SnowloggedVegetationBlock.Original original,DoubleBlockHalf half) {
        return defaultBlockState().setValue(ORIGINAL,original).setValue(HALF,half);
    }

    private static BlockState iceState(BlockState state,boolean frozen,int layers,boolean natural) {
        return state.setValue(FROZEN,frozen).setValue(ICE_LAYERS,layers).setValue(NATURAL,frozen&&natural);
    }

    private static PuddleloggedVegetationBlock registered(ServerLevel level) {
        Registry<Block> blocks=level.registryAccess().lookupOrThrow(Registries.BLOCK);
        Block registered=blocks.getOptional(KEY).orElse(null);
        return registered instanceof PuddleloggedVegetationBlock puddlelogged?puddlelogged:null;
    }

    private static boolean setOne(ServerLevel level,BlockPos pos,BlockState state,int flags) {
        BlockState current=level.getBlockState(pos);
        return current==state||level.setBlock(pos,state,flags);
    }

    private static boolean setPair(ServerLevel level,BlockPos lowerPos,BlockState oldLower,BlockState oldUpper,
                                   BlockState newLower,BlockState newUpper,int flags) {
        if(oldLower==newLower&&oldUpper==newUpper) return true;
        BlockPos upperPos=lowerPos.above();
        int quietFlags=SnowloggedVegetationBlock.pairWriteFlags(flags);
        if(oldUpper!=newUpper&&!level.setBlock(upperPos,newUpper,quietFlags)) return false;
        if(oldLower!=newLower&&!level.setBlock(lowerPos,newLower,quietFlags)) {
            if(oldUpper!=newUpper) level.setBlock(upperPos,oldUpper,quietFlags);
            return false;
        }
        if(oldUpper!=newUpper) finishPairWrite(level,upperPos,oldUpper,newUpper,flags);
        if(oldLower!=newLower) finishPairWrite(level,lowerPos,oldLower,newLower,flags);
        return true;
    }

    private static void finishPairWrite(ServerLevel level,BlockPos pos,BlockState oldState,BlockState newState,int flags) {
        if((flags&Block.UPDATE_NEIGHBORS)!=0) level.updateNeighborsAt(pos,oldState.getBlock());
        int shapeFlags=flags&~(Block.UPDATE_NEIGHBORS|Block.UPDATE_SUPPRESS_DROPS);
        oldState.updateIndirectNeighbourShapes(level,pos,shapeFlags,Block.UPDATE_LIMIT);
        newState.updateNeighbourShapes(level,pos,shapeFlags,Block.UPDATE_LIMIT);
        newState.updateIndirectNeighbourShapes(level,pos,shapeFlags,Block.UPDATE_LIMIT);
    }

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        BlockState plant=restoredState(state);
        VoxelShape plantShape=plant==null?Shapes.empty():plant.getShape(level,pos,context);
        if(state.getValue(HALF)==DoubleBlockHalf.UPPER) return plantShape;
        VoxelShape cover=isFrozen(state)?IceSheetBlock.volume(iceLayers(state)):PUDDLE_SHAPE;
        return Shapes.or(plantShape,cover);
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return isFrozen(state)&&state.getValue(HALF)==DoubleBlockHalf.LOWER
                ?IceSheetBlock.volume(iceLayers(state)):Shapes.empty();
    }
    @Override protected VoxelShape getBlockSupportShape(BlockState state,BlockGetter level,BlockPos pos) {
        return isFrozen(state)&&state.getValue(HALF)==DoubleBlockHalf.LOWER
                ?IceSheetBlock.volume(iceLayers(state)):Shapes.empty();
    }
    @Override protected VoxelShape getVisualShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return !isFrozen(state);}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}
    @Override protected boolean skipRendering(BlockState state,BlockState neighbor,Direction direction) {
        int depth=IceSheetBlock.visibleLayers(state);
        return depth>0&&direction.getAxis().isHorizontal()&&IceSheetBlock.visibleLayers(neighbor)>=depth
                ||super.skipRendering(state,neighbor,direction);
    }
    @Override protected Optional<ResourceKey<BlockSoundSet>> getSounds(BlockState state) {
        return isFrozen(state)?Optional.of(BlockSoundSets.GLASS):super.getSounds(state);
    }

    /** A plain block item handles bare sheets; this intercept keeps the same item from replacing the preserved plant. */
    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,Player player,
                                                    InteractionHand hand,BlockHitResult hit) {
        boolean sheet=stack.getItem() instanceof BlockItem item&&item.getBlock() instanceof IceSheetBlock;
        if(!sheet||!isFrozen(state)||iceLayers(state)>=16)
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        if(level.isClientSide()) return InteractionResult.SUCCESS;
        if(!(level instanceof ServerLevel server)||!placePlayerIceLayer(server,pos,Block.UPDATE_ALL))
            return InteractionResult.PASS;
        if(!player.getAbilities().instabuild) stack.shrink(1);
        return InteractionResult.SUCCESS;
    }

    /** The sheet item must never replace a preserved plant; frozen growth is handled by useItemOn. */
    @Override protected boolean canBeReplaced(BlockState state,net.minecraft.world.item.context.BlockPlaceContext context) {
        if(context.getItemInHand().getItem() instanceof BlockItem item&&item.getBlock() instanceof IceSheetBlock) return false;
        return super.canBeReplaced(state,context);
    }

    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        SnowloggedVegetationBlock.Original original=state.getValue(ORIGINAL);
        if(!original.tall&&state.getValue(HALF)==DoubleBlockHalf.UPPER) return false;
        if(state.getValue(HALF)==DoubleBlockHalf.LOWER) return original.vanillaLower().canSurvive(level,pos);
        BlockState lower=level.getBlockState(pos.below());
        return isPuddlelogged(lower)&&lower.getBlock()==state.getBlock()
                &&lower.getValue(HALF)==DoubleBlockHalf.LOWER&&lower.getValue(ORIGINAL)==original;
    }

    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return !state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }

    public record Capture(BlockPos lowerPos,BlockState lower,Optional<BlockState> upper) {
        public Capture {
            if(lowerPos==null||lower==null||upper==null) throw new IllegalArgumentException("complete capture required");
            lowerPos=lowerPos.immutable();
        }
    }
}
