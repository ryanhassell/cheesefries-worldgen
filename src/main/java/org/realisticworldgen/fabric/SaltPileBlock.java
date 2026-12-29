package org.realisticworldgen.fabric;

import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jspecify.annotations.Nullable;

/** Snow's stacking and shapes, with mineral support. Only new dry player piles salt a path.
 *
 *  R230. Waterloggable, keeping its layers: salt precipitates out of a concentrated brine and settles on the bed under
 *  the water, so a pile has to be able to lie in it. {@link #WATERLOGGED} defaults to false, which is what every salt
 *  pile saved before the property existed loads as; the blockstate file names layers only, so each of its eight
 *  models serves both the dry and the drowned state; the loot table reads layers only, so a drowned pile drops what a
 *  dry one does. Generated and pre-existing piles default to PLACED=false. Waterlogged piles never tick.
 *  Placed in water it takes the water in, a bucket can fill or empty it, and a
 *  waterlogged pile keeps the water scheduled to flow as any other waterlogged block does. */
public final class SaltPileBlock extends SnowLayerBlock implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;

    public static final BooleanProperty PLACED=BooleanProperty.create("placed");

    public SaltPileBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LAYERS,1).setValue(WATERLOGGED,false).setValue(PLACED,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(LAYERS,WATERLOGGED,PLACED);}
    @Override protected boolean isRandomlyTicking(BlockState state) {
        return state.getValue(PLACED)&&!state.getValue(WATERLOGGED);
    }

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(!isRandomlyTicking(state)) return;
        thinPath(pos,p->{
            if(!level.isInWorldBounds(p)) return Blocks.BARRIER.defaultBlockState();
            var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
            return chunk==null?Blocks.BARRIER.defaultBlockState():chunk.getBlockState(p);
        },(p,target)->{
            if(target.is(Blocks.SNOW)) {
                int layers=target.getValue(LAYERS);
                level.setBlockAndUpdate(p,layers==1?Blocks.AIR.defaultBlockState():target.setValue(LAYERS,layers-1));
                return;
            }
            // Only weather-owned brittle ice represents a frozen water source.
            if(target.is(Blocks.BRITTLE_ICE)&&!SeasonalIceService.frozenSource(level,p)) return;
            var melt=level.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES,p)
                    ?Blocks.AIR:Blocks.WATER;
            if(level.setBlockAndUpdate(p,melt.defaultBlockState()))
                level.gameEvent(GameEvent.BLOCK_DESTROY,p,GameEvent.Context.of(target));
        });
    }

    /** NO-18a. Twelve neighbouring columns at most. Work on the path or its exposed floor,
     *  never the pile's own support. A wall stops the effect from reaching the far side. */
    static void thinPath(BlockPos origin,Function<BlockPos,BlockState> read,BiConsumer<BlockPos,BlockState> thaw) {
        for(int x=-2;x<=2;x++) for(int z=-2;z<=2;z++) {
            int distance=Math.abs(x)+Math.abs(z);
            if(distance==0||distance>2) continue;
            var pos=origin.offset(x,0,z);
            if(distance==2) {
                boolean viaX=x!=0&&open(read.apply(origin.offset(Integer.signum(x),0,0)));
                boolean viaZ=z!=0&&open(read.apply(origin.offset(0,0,Integer.signum(z))));
                if(!viaX&&!viaZ) continue;
            }
            var surface=read.apply(pos);
            if(surface.is(Blocks.SNOW)) thaw.accept(pos,surface);
            else if(ice(surface)&&read.apply(pos.above()).isAir()) thaw.accept(pos,surface);
            else if(surface.isAir()&&x*x+z*z<=3) {
                var floor=read.apply(pos.below());
                if(ice(floor)) thaw.accept(pos.below(),floor);
            }
        }
    }

    private static boolean open(BlockState state) {
        return state.isAir()||state.is(Blocks.SNOW)||state.is(WorldgenContent.SALT_PILE);
    }

    private static boolean ice(BlockState state) {
        return state.is(Blocks.ICE)||state.is(Blocks.BRITTLE_ICE)||state.is(WorldgenContent.SEASONAL_ICE);
    }

    /** No item: an empty hand reads as this block's item, and vanilla's snow test would recurse through a
     *  DirectionalPlaceContext (a falling block landing) forever. An empty hand only replaces the thinnest layer. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().isEmpty()?state.getValue(LAYERS)==1:super.canBeReplaced(state,context);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();var support=level.getBlockState(below);
        return support.is(this)&&support.getValue(LAYERS)==8
                ||support.isFaceSturdy(level,below,Direction.UP);
    }
    /** A layer added to a pile keeps the pile's water; a new pile takes in the water source it is placed into. */
    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var state=super.getStateForPlacement(context);
        if(state==null||context.getLevel().getBlockState(context.getClickedPos()).is(this)) return state;
        return state.setValue(PLACED,context.getPlayer()!=null)
                .setValue(WATERLOGGED,context.getLevel().getFluidState(context.getClickedPos()).isSourceOfType(Fluids.WATER));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbourState,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        // A pile that loses its support is destroyed as snow is; the level's destroyBlock leaves the water it held.
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbourState,random);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
}
