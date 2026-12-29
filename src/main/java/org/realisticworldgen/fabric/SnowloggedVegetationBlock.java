package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.InsideBlockEffectType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.Vec3;

/**
 * A weather-owned snow layer and the vanilla plant it covers, in one persisted block state.
 *
 * <p>The block never guesses what should grow back. {@link #ORIGINAL} records the exact supported plant family and
 * {@link #HALF} records paired plants. Tall grass and large ferns are converted and restored only while both halves
 * are loaded and still form the exact owned pair. Snow left on the lower half can melt without restoring a plant
 * through a player edit.</p>
 *
 * <p>Ordinary snow occupies the lower half at vanilla layer heights. Powder in a tall plant can reach sixteen total
 * layers: the lower state carries the first eight and the upper state carries the next eight. Both states mirror the
 * total {@link #LAYERS}, which makes absolute-depth retries idempotent and lets persistence checks reject torn pairs.</p>
 */
public final class SnowloggedVegetationBlock extends Block {
    public static final Identifier ID=Identifier.fromNamespaceAndPath("realistic_worldgen","snowlogged_vegetation");
    public static final ResourceKey<Block> KEY=ResourceKey.create(Registries.BLOCK,ID);
    /** Total base depth. Ordinary snow and single plants use 1..8; powder in a tall pair uses 1..16. */
    public static final IntegerProperty LAYERS=IntegerProperty.create("layers",1,16);
    public static final EnumProperty<Original> ORIGINAL=EnumProperty.create("original",Original.class);
    public static final EnumProperty<Kind> KIND=EnumProperty.create("kind",Kind.class);
    public static final EnumProperty<DoubleBlockHalf> HALF=BlockStateProperties.DOUBLE_BLOCK_HALF;

    private static final VoxelShape[] SNOW_SHAPES=Block.boxes(8,layers->Block.column(16,0,layers*2));

    public SnowloggedVegetationBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LAYERS,1).setValue(ORIGINAL,Original.SHORT_GRASS)
                .setValue(KIND,Kind.SNOW).setValue(HALF,DoubleBlockHalf.LOWER));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(LAYERS,ORIGINAL,KIND,HALF);
    }

    /** True for this block type, including an unregistered instance used by a focused state test. */
    public static boolean isSnowlogged(BlockState state) {return state.getBlock() instanceof SnowloggedVegetationBlock;}

    /** The persisted depth, or zero when the state is not snowlogged vegetation. */
    public static int layers(BlockState state) {return isSnowlogged(state)?state.getValue(LAYERS):0;}

    /** The persisted snow material, or null when the state is not snowlogged vegetation. */
    public static Kind kind(BlockState state) {return isSnowlogged(state)?state.getValue(KIND):null;}

    /** More than half a block of powder snow applies vanilla freezing while an entity is within the snow volume. */
    public static boolean powderFreezes(BlockState state) {
        return isSnowlogged(state)&&state.getValue(KIND)==Kind.POWDER&&localSnowLayers(state)>4;
    }

    /** Snow volume inside this half: lower 1..8, then upper 1..8 for a tall powder pair. */
    public static int localSnowLayers(BlockState state) {
        if(!isSnowlogged(state)) return 0;
        int total=state.getValue(LAYERS);
        if(state.getValue(HALF)==DoubleBlockHalf.LOWER) return Math.min(8,total);
        return state.getValue(KIND)==Kind.POWDER&&state.getValue(ORIGINAL).tall?Math.max(0,total-8):0;
    }

    /** Local powder volume only; zero for ordinary snow and non-owned states. */
    public static int powderLocalLayers(BlockState state) {
        return isSnowlogged(state)&&state.getValue(KIND)==Kind.POWDER?localSnowLayers(state):0;
    }

    public static int powderStackOffset(BlockState state) {
        return isSnowlogged(state)&&state.getValue(KIND)==Kind.POWDER?state.getValue(ORIGINAL).tall?2:1:0;
    }

    /** Loaded-only total-depth query; zero means not an intact owned powder base. */
    public static int powderTotalLayers(ServerLevel level,BlockPos position,BlockState state) {
        if(!isSnowlogged(state)||state.getValue(KIND)!=Kind.POWDER) return 0;
        BlockPos lowerPos=anchor(position,state);
        if(!level.hasChunkAt(lowerPos)) return 0;
        BlockState lower=level.getBlockState(lowerPos);
        if(!isSnowlogged(lower)||lower.getValue(KIND)!=Kind.POWDER||lower.getValue(HALF)!=DoubleBlockHalf.LOWER) return 0;
        if(!lower.getValue(ORIGINAL).tall) return lower.getValue(LAYERS);
        BlockPos upperPos=lowerPos.above();
        return level.hasChunkAt(upperPos)&&intactTallPair(lower,level.getBlockState(upperPos))?lower.getValue(LAYERS):0;
    }

    /** Returns the lower anchor for a supported vanilla or snowlogged upper half. */
    public static BlockPos anchor(BlockPos pos,BlockState state) {
        if(isSnowlogged(state))
            return state.getValue(ORIGINAL).tall&&state.getValue(HALF)==DoubleBlockHalf.UPPER?pos.below():pos;
        if(PuddleloggedVegetationBlock.isPuddlelogged(state)) return PuddleloggedVegetationBlock.anchor(pos,state);
        Original original=Original.fromVanilla(state);
        return original!=null&&original.tall&&state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)==DoubleBlockHalf.UPPER
                ?pos.below():pos;
    }

    /**
     * Converts supported vegetation or sets an existing owned block to an absolute depth. No chunk is loaded by this
     * method. Tall plants are validated before either half is written and the first write suppresses neighbour updates,
     * so observers can only see the completed pair. A failed second write rolls the first one back.
     */
    public static boolean placeOrSet(ServerLevel level,BlockPos position,int targetLayers,int flags) {
        return placeOrSet(level,position,Kind.SNOW,targetLayers,flags);
    }

    public static boolean placePowderOrSet(ServerLevel level,BlockPos position,int totalLayers,int flags) {
        return placeOrSet(level,position,Kind.POWDER,totalLayers,flags);
    }

    /** Kind-aware form used by storm projection; retries set an absolute material and depth. */
    public static boolean placeOrSet(ServerLevel level,BlockPos position,Kind kind,int targetLayers,int flags) {
        if(kind==null) return false;
        if(targetLayers<1||targetLayers>16||!level.hasChunkAt(position)) return false;
        BlockState observed=level.getBlockState(position);
        BlockPos lowerPos=anchor(position,observed);
        if(!level.hasChunkAt(lowerPos)) return false;
        BlockState lower=level.getBlockState(lowerPos);
        SnowloggedVegetationBlock block=registered(level);
        if(block==null) return false;

        if(isSnowlogged(lower)) {
            Original original=lower.getValue(ORIGINAL);
            if(!validDepth(kind,original,targetLayers)) return false;
            if(lower.getValue(HALF)!=DoubleBlockHalf.LOWER) return false;
            if(!original.tall) {
                if(lower.getBlock()!=block||!original.vanillaLower().canSurvive(level,lowerPos)) return false;
                return setOne(level,lowerPos,lower.setValue(KIND,kind).setValue(LAYERS,targetLayers),flags);
            }
            BlockPos upperPos=lowerPos.above();
            if(!level.hasChunkAt(upperPos)) return false;
            BlockState upper=level.getBlockState(upperPos);
            if(lower.getBlock()!=block||!intactTallPair(lower,upper)) return false;
            BlockState newLower=lower.setValue(KIND,kind).setValue(LAYERS,targetLayers);
            BlockState newUpper=upper.setValue(KIND,kind).setValue(LAYERS,targetLayers);
            return setPair(level,lowerPos,lower,upper,newLower,newUpper,flags);
        }

        // Snow takes ownership from a puddle without briefly recreating the plant. The rain ledger observes the new
        // block identity and retires itself; the original plant identity remains in this block state for exact thaw.
        if(PuddleloggedVegetationBlock.isPuddlelogged(lower)) {
            if(PuddleloggedVegetationBlock.isFrozen(lower)) return false;
            Original original=lower.getValue(PuddleloggedVegetationBlock.ORIGINAL);
            if(!validDepth(kind,original,targetLayers)) return false;
            if(lower.getValue(PuddleloggedVegetationBlock.HALF)!=DoubleBlockHalf.LOWER) return false;
            BlockState newLower=block.state(original,DoubleBlockHalf.LOWER,kind,targetLayers);
            if(!original.tall) return setOne(level,lowerPos,newLower,flags);
            BlockPos upperPos=lowerPos.above();
            if(!level.hasChunkAt(upperPos)) return false;
            BlockState upper=level.getBlockState(upperPos);
            if(!PuddleloggedVegetationBlock.intactTallPair(lower,upper)) return false;
            return setPair(level,lowerPos,lower,upper,newLower,
                    block.state(original,DoubleBlockHalf.UPPER,kind,targetLayers),flags);
        }

        Original original=Original.fromVanilla(lower);
        if(original==null||!validDepth(kind,original,targetLayers)||!original.vanillaLower().canSurvive(level,lowerPos)) return false;
        BlockState newLower=block.state(original,DoubleBlockHalf.LOWER,kind,targetLayers);
        if(!original.tall) return setOne(level,lowerPos,newLower,flags);

        BlockPos upperPos=lowerPos.above();
        if(!level.hasChunkAt(upperPos)) return false;
        BlockState upper=level.getBlockState(upperPos);
        if(!original.matchesVanillaPair(lower,upper)) return false;
        BlockState newUpper=block.state(original,DoubleBlockHalf.UPPER,kind,targetLayers);
        return setPair(level,lowerPos,lower,upper,newLower,newUpper,flags);
    }

    /** One settled warm visit. Only thaw can lower the remaining snow after the upper half was removed. */
    static boolean meltUnmarkedLayer(ServerLevel level,BlockPos pos,int target) {
        if(target<0||target>=8||!level.hasChunkAt(pos)) return false;
        BlockState lower=level.getBlockState(pos);
        if(kind(lower)!=Kind.SNOW||lower.getValue(HALF)!=DoubleBlockHalf.LOWER||layers(lower)!=target+1) return false;
        if(target==0) return restore(level,pos,Block.UPDATE_ALL);
        if(lower.getValue(ORIGINAL).tall&&!isSnowlogged(level.getBlockState(pos.above())))
            return lower.getBlock()==registered(level)&&setOne(level,pos,lower.setValue(LAYERS,target),
                    Block.UPDATE_ALL|Block.UPDATE_KNOWN_SHAPE);
        return placeOrSet(level,pos,target,Block.UPDATE_ALL);
    }

    /**
     * Restores the recorded vanilla plant. If a player has changed either half of a tall pair, the changed half is
     * untouched and only the remaining weather-owned half is retired; the plant is not recreated through the edit.
     */
    public static boolean restore(ServerLevel level,BlockPos position,int flags) {
        if(!level.hasChunkAt(position)) return false;
        BlockState observed=level.getBlockState(position);
        if(!isSnowlogged(observed)) return false;
        BlockPos lowerPos=anchor(position,observed);
        if(!level.hasChunkAt(lowerPos)) return false;
        BlockState lower=level.getBlockState(lowerPos);
        SnowloggedVegetationBlock block=registered(level);
        if(block==null) return false;
        // The other half was replaced by a player. Retire only the half we still own; never recreate a plant through
        // the replacement. This also prevents an orphan provenance state from surviving warm weather forever.
        if(observed.getBlock()==block&&observed.getValue(HALF)==DoubleBlockHalf.UPPER&&lower.getBlock()!=block)
            return setOne(level,position,Blocks.AIR.defaultBlockState(),flags|Block.UPDATE_KNOWN_SHAPE);
        if(lower.getBlock()!=block||lower.getValue(HALF)!=DoubleBlockHalf.LOWER) return false;
        Original original=lower.getValue(ORIGINAL);
        if(!original.tall) return setOne(level,lowerPos,original.vanillaLower(),flags);

        BlockPos upperPos=lowerPos.above();
        if(!level.hasChunkAt(upperPos)) return false;
        BlockState upper=level.getBlockState(upperPos);
        if(!intactTallPair(lower,upper)) {
            if(!setOne(level,lowerPos,Blocks.AIR.defaultBlockState(),flags|Block.UPDATE_KNOWN_SHAPE)) return false;
            // Keep the edited upper block quiet, but let the supporting turf recompute its snow flag.
            BlockPos soil=lowerPos.below();
            if((flags&Block.UPDATE_KNOWN_SHAPE)==0&&level.getBlockState(soil).getValueOrElse(BlockStateProperties.SNOWY,false))
                level.neighborShapeChanged(Direction.UP,soil,lowerPos,level.getBlockState(lowerPos),
                        pairWriteFlags(flags)&~Block.UPDATE_SUPPRESS_DROPS,Block.UPDATE_LIMIT-1);
            return true;
        }
        return setPair(level,lowerPos,lower,upper,original.vanillaLower(),original.vanillaUpper(),flags);
    }

    /** Pure state conversion used by registration tests and by the level-aware implementation above. */
    public BlockState coveredState(BlockState vanilla,int targetLayers) {
        return coveredState(vanilla,Kind.SNOW,targetLayers);
    }

    /** Pure kind-aware state conversion used by focused policy and registration tests. */
    public BlockState coveredState(BlockState vanilla,Kind kind,int targetLayers) {
        if(kind==null) return null;
        if(targetLayers<1||targetLayers>16) return null;
        Original original=Original.fromVanilla(vanilla);
        if(original==null&&PuddleloggedVegetationBlock.isPuddlelogged(vanilla)
                &&!PuddleloggedVegetationBlock.isFrozen(vanilla))
            original=vanilla.getValue(PuddleloggedVegetationBlock.ORIGINAL);
        if(original==null||!validDepth(kind,original,targetLayers)) return null;
        DoubleBlockHalf half=original.tall?vanilla.getValue(HALF):DoubleBlockHalf.LOWER;
        return state(original,half,kind,targetLayers);
    }

    /** Pure inverse of {@link #coveredState}; returns null for another block type or an invalid short upper state. */
    public static BlockState restoredState(BlockState snowlogged) {
        if(!isSnowlogged(snowlogged)) return null;
        Original original=snowlogged.getValue(ORIGINAL);
        DoubleBlockHalf half=snowlogged.getValue(HALF);
        if(!original.tall&&half==DoubleBlockHalf.UPPER) return null;
        return half==DoubleBlockHalf.UPPER?original.vanillaUpper():original.vanillaLower();
    }

    /** Exact ownership check shared by conversion, thaw and focused tests. */
    public static boolean intactTallPair(BlockState lower,BlockState upper) {
        return isSnowlogged(lower)&&isSnowlogged(upper)&&lower.getBlock()==upper.getBlock()
                &&lower.getValue(HALF)==DoubleBlockHalf.LOWER&&upper.getValue(HALF)==DoubleBlockHalf.UPPER
                &&lower.getValue(ORIGINAL).tall&&lower.getValue(ORIGINAL)==upper.getValue(ORIGINAL)
                &&lower.getValue(KIND)==upper.getValue(KIND)
                &&lower.getValue(LAYERS).equals(upper.getValue(LAYERS));
    }

    private BlockState state(Original original,DoubleBlockHalf half,Kind kind,int layers) {
        return defaultBlockState().setValue(ORIGINAL,original).setValue(HALF,half).setValue(KIND,kind).setValue(LAYERS,layers);
    }

    private static boolean validDepth(Kind kind,Original original,int layers) {
        return layers>=1&&layers<=(kind==Kind.POWDER&&original.tall?16:8);
    }

    private static SnowloggedVegetationBlock registered(ServerLevel level) {
        Registry<Block> blocks=level.registryAccess().lookupOrThrow(Registries.BLOCK);
        Block registered=blocks.getOptional(KEY).orElse(null);
        return registered instanceof SnowloggedVegetationBlock snowlogged?snowlogged:null;
    }

    private static boolean setOne(ServerLevel level,BlockPos pos,BlockState state,int flags) {
        BlockState current=level.getBlockState(pos);
        return current==state||level.setBlock(pos,state,flags);
    }

    private static boolean setPair(ServerLevel level,BlockPos lowerPos,BlockState oldLower,BlockState oldUpper,
                                   BlockState newLower,BlockState newUpper,int flags) {
        if(oldLower==newLower&&oldUpper==newUpper) return true;
        BlockPos upperPos=lowerPos.above();
        int quietFlags=pairWriteFlags(flags);
        if(oldUpper!=newUpper&&!level.setBlock(upperPos,newUpper,quietFlags)) return false;
        if(oldLower!=newLower&&!level.setBlock(lowerPos,newLower,quietFlags)) {
            if(oldUpper!=newUpper) level.setBlock(upperPos,oldUpper,quietFlags);
            return false;
        }
        // UPDATE_KNOWN_SHAPE prevented either transient half from asking the other to survive. Now that the exact pair
        // exists, publish the shape/neighbor effects for the completed states only.
        if(oldUpper!=newUpper) finishPairWrite(level,upperPos,oldUpper,newUpper,flags);
        if(oldLower!=newLower) finishPairWrite(level,lowerPos,oldLower,newLower,flags);
        return true;
    }

    static int pairWriteFlags(int flags) {return (flags&~Block.UPDATE_NEIGHBORS)|Block.UPDATE_KNOWN_SHAPE;}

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
        int local=localSnowLayers(state);
        return local>0?Shapes.or(plantShape,SNOW_SHAPES[local]):plantShape;
    }

    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        int local=localSnowLayers(state);
        if(local==0) return Shapes.empty();
        if(state.getValue(KIND)==Kind.SNOW) return SNOW_SHAPES[local-1];
        if(context instanceof EntityCollisionContext entityContext&&entityContext.getEntity()!=null) {
            Entity entity=entityContext.getEntity();
            VoxelShape surface=SNOW_SHAPES[local];
            if(entity.fallDistance>2.5) return SNOW_SHAPES[Math.min(7,local)];
            if(!(entity instanceof FallingBlockEntity)&&PowderSnowBlock.canEntityWalkOnPowderSnow(entity)
                    &&context.isAbove(surface,pos,false)&&!context.isDescending()) return surface;
        }
        return Shapes.empty();
    }

    @Override protected VoxelShape getEntityInsideCollisionShape(BlockState state,BlockGetter level,BlockPos pos,Entity entity) {
        return state.getValue(KIND)==Kind.POWDER&&localSnowLayers(state)>0
                ?SNOW_SHAPES[localSnowLayers(state)]:super.getEntityInsideCollisionShape(state,level,pos,entity);
    }

    @Override protected VoxelShape getBlockSupportShape(BlockState state,BlockGetter level,BlockPos pos) {
        int local=localSnowLayers(state);
        return local>0?SNOW_SHAPES[local]:Shapes.empty();
    }

    @Override protected VoxelShape getVisualShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        int local=localSnowLayers(state);
        return local>0&&state.getValue(KIND)==Kind.SNOW?SNOW_SHAPES[local]:Shapes.empty();
    }

    @Override protected boolean useShapeForLightOcclusion(BlockState state) {return true;}
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos) {
        return localSnowLayers(state)==8?.2F:1F;
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {
        if(state.getValue(KIND)==Kind.POWDER) return true;
        int local=localSnowLayers(state);
        return type==PathComputationType.LAND&&local>0&&local<5;
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        Original original=state.getValue(ORIGINAL);
        if(!original.tall&&state.getValue(HALF)==DoubleBlockHalf.UPPER) return false;
        if(state.getValue(HALF)==DoubleBlockHalf.LOWER) return original.vanillaLower().canSurvive(level,pos);
        BlockState lower=level.getBlockState(pos.below());
        return isSnowlogged(lower)&&lower.getBlock()==state.getBlock()
                &&lower.getValue(HALF)==DoubleBlockHalf.LOWER&&lower.getValue(ORIGINAL)==original;
    }

    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        // Missing lower support is safe to remove. A missing upper half is retained: it is the provenance needed to
        // avoid recreating a player-edited block during thaw.
        return !state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }

    @Override protected void entityInside(BlockState state,Level level,BlockPos pos,Entity entity,
                                          InsideBlockEffectApplier effects,boolean intersects) {
        int local=localSnowLayers(state);
        if(state.getValue(KIND)!=Kind.POWDER||local==0) return;
        double snowTop=pos.getY()+local/8.0;
        if(entity.getBoundingBox().minY>=snowTop) return;
        entity.makeStuckInBlock(state,new Vec3(.9,1.5,.9));
        effects.apply(InsideBlockEffectType.EXTINGUISH);
        if(powderFreezes(state)) effects.apply(InsideBlockEffectType.FREEZE);
    }

    @Override public void fallOn(Level level,BlockState state,BlockPos pos,Entity entity,double fallDistance) {
        if(state.getValue(KIND)==Kind.POWDER)
            Blocks.POWDER_SNOW.fallOn(level,Blocks.POWDER_SNOW.defaultBlockState(),pos,entity,fallDistance);
        else super.fallOn(level,state,pos,entity,fallDistance);
    }

    public enum Kind implements StringRepresentable {
        SNOW("snow"),POWDER("powder");
        private final String serialized;
        Kind(String serialized) {this.serialized=serialized;}
        @Override public String getSerializedName() {return serialized;}
    }

    public enum Original implements StringRepresentable {
        SHORT_GRASS("short_grass",Blocks.SHORT_GRASS,false),
        SHORT_DRY_GRASS("short_dry_grass",Blocks.SHORT_DRY_GRASS,false),
        TALL_DRY_GRASS("tall_dry_grass",Blocks.TALL_DRY_GRASS,false),
        FERN("fern",Blocks.FERN,false),
        TALL_GRASS("tall_grass",Blocks.TALL_GRASS,true),
        LARGE_FERN("large_fern",Blocks.LARGE_FERN,true),
        DANDELION("dandelion",Blocks.DANDELION,false),
        GOLDEN_DANDELION("golden_dandelion",Blocks.GOLDEN_DANDELION,false),
        OPEN_EYEBLOSSOM("open_eyeblossom",Blocks.OPEN_EYEBLOSSOM,false),
        CLOSED_EYEBLOSSOM("closed_eyeblossom",Blocks.CLOSED_EYEBLOSSOM,false),
        POPPY("poppy",Blocks.POPPY,false),
        BLUE_ORCHID("blue_orchid",Blocks.BLUE_ORCHID,false),
        ALLIUM("allium",Blocks.ALLIUM,false),
        AZURE_BLUET("azure_bluet",Blocks.AZURE_BLUET,false),
        RED_TULIP("red_tulip",Blocks.RED_TULIP,false),
        ORANGE_TULIP("orange_tulip",Blocks.ORANGE_TULIP,false),
        WHITE_TULIP("white_tulip",Blocks.WHITE_TULIP,false),
        PINK_TULIP("pink_tulip",Blocks.PINK_TULIP,false),
        OXEYE_DAISY("oxeye_daisy",Blocks.OXEYE_DAISY,false),
        CORNFLOWER("cornflower",Blocks.CORNFLOWER,false),
        LILY_OF_THE_VALLEY("lily_of_the_valley",Blocks.LILY_OF_THE_VALLEY,false),
        WITHER_ROSE("wither_rose",Blocks.WITHER_ROSE,false),
        TORCHFLOWER("torchflower",Blocks.TORCHFLOWER,false),
        SUNFLOWER("sunflower",Blocks.SUNFLOWER,true),
        LILAC("lilac",Blocks.LILAC,true),
        ROSE_BUSH("rose_bush",Blocks.ROSE_BUSH,true),
        PEONY("peony",Blocks.PEONY,true),
        PITCHER_PLANT("pitcher_plant",Blocks.PITCHER_PLANT,true),
        PINK_PETALS_1_NORTH("pink_petals_1_north",Blocks.PINK_PETALS,false,1,Direction.NORTH),
        PINK_PETALS_1_EAST("pink_petals_1_east",Blocks.PINK_PETALS,false,1,Direction.EAST),
        PINK_PETALS_1_SOUTH("pink_petals_1_south",Blocks.PINK_PETALS,false,1,Direction.SOUTH),
        PINK_PETALS_1_WEST("pink_petals_1_west",Blocks.PINK_PETALS,false,1,Direction.WEST),
        PINK_PETALS_2_NORTH("pink_petals_2_north",Blocks.PINK_PETALS,false,2,Direction.NORTH),
        PINK_PETALS_2_EAST("pink_petals_2_east",Blocks.PINK_PETALS,false,2,Direction.EAST),
        PINK_PETALS_2_SOUTH("pink_petals_2_south",Blocks.PINK_PETALS,false,2,Direction.SOUTH),
        PINK_PETALS_2_WEST("pink_petals_2_west",Blocks.PINK_PETALS,false,2,Direction.WEST),
        PINK_PETALS_3_NORTH("pink_petals_3_north",Blocks.PINK_PETALS,false,3,Direction.NORTH),
        PINK_PETALS_3_EAST("pink_petals_3_east",Blocks.PINK_PETALS,false,3,Direction.EAST),
        PINK_PETALS_3_SOUTH("pink_petals_3_south",Blocks.PINK_PETALS,false,3,Direction.SOUTH),
        PINK_PETALS_3_WEST("pink_petals_3_west",Blocks.PINK_PETALS,false,3,Direction.WEST),
        PINK_PETALS_4_NORTH("pink_petals_4_north",Blocks.PINK_PETALS,false,4,Direction.NORTH),
        PINK_PETALS_4_EAST("pink_petals_4_east",Blocks.PINK_PETALS,false,4,Direction.EAST),
        PINK_PETALS_4_SOUTH("pink_petals_4_south",Blocks.PINK_PETALS,false,4,Direction.SOUTH),
        PINK_PETALS_4_WEST("pink_petals_4_west",Blocks.PINK_PETALS,false,4,Direction.WEST),
        WILDFLOWERS_1_NORTH("wildflowers_1_north",Blocks.WILDFLOWERS,false,1,Direction.NORTH),
        WILDFLOWERS_1_EAST("wildflowers_1_east",Blocks.WILDFLOWERS,false,1,Direction.EAST),
        WILDFLOWERS_1_SOUTH("wildflowers_1_south",Blocks.WILDFLOWERS,false,1,Direction.SOUTH),
        WILDFLOWERS_1_WEST("wildflowers_1_west",Blocks.WILDFLOWERS,false,1,Direction.WEST),
        WILDFLOWERS_2_NORTH("wildflowers_2_north",Blocks.WILDFLOWERS,false,2,Direction.NORTH),
        WILDFLOWERS_2_EAST("wildflowers_2_east",Blocks.WILDFLOWERS,false,2,Direction.EAST),
        WILDFLOWERS_2_SOUTH("wildflowers_2_south",Blocks.WILDFLOWERS,false,2,Direction.SOUTH),
        WILDFLOWERS_2_WEST("wildflowers_2_west",Blocks.WILDFLOWERS,false,2,Direction.WEST),
        WILDFLOWERS_3_NORTH("wildflowers_3_north",Blocks.WILDFLOWERS,false,3,Direction.NORTH),
        WILDFLOWERS_3_EAST("wildflowers_3_east",Blocks.WILDFLOWERS,false,3,Direction.EAST),
        WILDFLOWERS_3_SOUTH("wildflowers_3_south",Blocks.WILDFLOWERS,false,3,Direction.SOUTH),
        WILDFLOWERS_3_WEST("wildflowers_3_west",Blocks.WILDFLOWERS,false,3,Direction.WEST),
        WILDFLOWERS_4_NORTH("wildflowers_4_north",Blocks.WILDFLOWERS,false,4,Direction.NORTH),
        WILDFLOWERS_4_EAST("wildflowers_4_east",Blocks.WILDFLOWERS,false,4,Direction.EAST),
        WILDFLOWERS_4_SOUTH("wildflowers_4_south",Blocks.WILDFLOWERS,false,4,Direction.SOUTH),
        WILDFLOWERS_4_WEST("wildflowers_4_west",Blocks.WILDFLOWERS,false,4,Direction.WEST);

        private final String serialized;
        private final Block vanilla;
        public final boolean tall;
        private final int flowerAmount;
        private final Direction facing;

        Original(String serialized,Block vanilla,boolean tall) {
            this(serialized,vanilla,tall,0,null);
        }
        Original(String serialized,Block vanilla,boolean tall,int flowerAmount,Direction facing) {
            this.serialized=serialized;this.vanilla=vanilla;this.tall=tall;
            this.flowerAmount=flowerAmount;this.facing=facing;
        }
        @Override public String getSerializedName() {return serialized;}
        public BlockState vanillaLower() {
            BlockState state=vanilla.defaultBlockState();
            if(tall) state=state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.LOWER);
            if(flowerAmount>0) state=state.setValue(BlockStateProperties.FLOWER_AMOUNT,flowerAmount)
                    .setValue(BlockStateProperties.HORIZONTAL_FACING,facing);
            return state;
        }
        public BlockState vanillaUpper() {
            if(!tall) throw new IllegalStateException(serialized+" has no upper half");
            return vanilla.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.UPPER);
        }
        boolean matchesVanillaPair(BlockState lower,BlockState upper) {
            return tall&&lower==vanillaLower()&&upper==vanillaUpper();
        }
        static Original fromVanilla(BlockState state) {
            for(Original original:values())
                if(state==original.vanillaLower()||original.tall&&state==original.vanillaUpper()) return original;
            return null;
        }
    }
}
