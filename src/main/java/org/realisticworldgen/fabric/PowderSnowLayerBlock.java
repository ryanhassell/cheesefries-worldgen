package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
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
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.util.RandomSource;

/** Weather-owned, layered powder snow. It has no bucket form and never represents additional water mass. */
public final class PowderSnowLayerBlock extends Block {
    public static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"powder_snow_layer");
    public static final ResourceKey<Block> KEY=ResourceKey.create(Registries.BLOCK,ID);
    public static final IntegerProperty LAYERS=BlockStateProperties.LAYERS;
    public static final int FREEZING_LAYERS=5;
    private static final VoxelShape[] SHAPES=Block.boxes(8,layers->Block.column(16,0,layers*2));

    public PowderSnowLayerBlock(BlockBehaviour.Properties properties) {
        super(properties);registerDefaultState(stateDefinition.any().setValue(LAYERS,1));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){builder.add(LAYERS);}
    public static boolean isLayer(BlockState state){return state.getBlock() instanceof PowderSnowLayerBlock;}
    public static int layers(BlockState state){return isLayer(state)?state.getValue(LAYERS):0;}
    public static boolean freezes(BlockState state){return freezes(layers(state));}
    static boolean freezes(int layers){return layers>=FREEZING_LAYERS;}
    static boolean walksOnPowder(Entity entity){return PowderSnowBlock.canEntityWalkOnPowderSnow(entity);}
    static VoxelShape volume(int layers){return SHAPES[Math.clamp(layers,1,8)];}
    static boolean intersectsVolume(AABB box,BlockPos pos,int layers) {
        double top=pos.getY()+Math.clamp(layers,1,8)/8.0;
        return box.maxX>pos.getX()&&box.minX<pos.getX()+1&&box.maxY>pos.getY()&&box.minY<top
                &&box.maxZ>pos.getZ()&&box.minZ<pos.getZ()+1;
    }

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return volume(state.getValue(LAYERS));
    }
    @Override protected VoxelShape getEntityInsideCollisionShape(BlockState state,BlockGetter level,BlockPos pos,Entity entity) {
        return volume(state.getValue(LAYERS));
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        VoxelShape volume=volume(state.getValue(LAYERS));
        if(context.isPlacement())return volume;
        if(context instanceof EntityCollisionContext entityContext) {
            Entity entity=entityContext.getEntity();
            if(entity!=null&&(entity.fallDistance>2.5||entity instanceof FallingBlockEntity))return volume;
            if(entity!=null&&walksOnPowder(entity)
                    &&context.isAbove(volume,pos,false)&&!context.isDescending())return volume;
        }
        return Shapes.empty();
    }
    @Override protected VoxelShape getVisualShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){return Shapes.empty();}
    @Override protected VoxelShape getBlockSupportShape(BlockState state,BlockGetter level,BlockPos pos){return volume(state.getValue(LAYERS));}
    @Override protected boolean useShapeForLightOcclusion(BlockState state){return true;}
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos){return state.getValue(LAYERS)==8?.2F:1F;}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type){return true;}

    @Override protected void entityInside(BlockState state,Level level,BlockPos pos,Entity entity,
                                          InsideBlockEffectApplier effects,boolean intersects) {
        if(!intersectsVolume(entity.getBoundingBox(),pos,state.getValue(LAYERS)))return;
        entity.makeStuckInBlock(state,new Vec3(.9,1.5,.9));
        if(freezes(state))effects.apply(InsideBlockEffectType.FREEZE);
        effects.apply(InsideBlockEffectType.EXTINGUISH);
    }

    /** Vanilla powder only plays its soft landing sound here; delegating also prevents ordinary Block fall damage. */
    @Override public void fallOn(Level level,BlockState state,BlockPos pos,Entity entity,double fallDistance) {
        Blocks.POWDER_SNOW.fallOn(level,Blocks.POWDER_SNOW.defaultBlockState(),pos,entity,fallDistance);
    }

    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        BlockState below=level.getBlockState(pos.below());
        if(SurfaceSnowBlock.brittleRoof(below,level,pos)) return false;
        return below.isFaceSturdy(level,pos.below(),Direction.UP)
                ||WeatherLoggedCoverAccess.supportsAbove(level,pos.below())
                ||isLayer(below)&&below.getValue(LAYERS)==8
                ||SnowloggedVegetationBlock.isSnowlogged(below)
                    &&SnowloggedVegetationBlock.kind(below)==SnowloggedVegetationBlock.Kind.POWDER
                    &&SnowloggedVegetationBlock.powderLocalLayers(below)==8;
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
}
