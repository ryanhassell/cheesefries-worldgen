package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Legacy block. Keep all five state properties and their defaults for saved chunks.
 *  Only player placements carry recoverable tubes and stored flecks. */
public final class CaddisBlock extends CountedLitterBlock {
    public static final IntegerProperty TUBES=IntegerProperty.create("tubes",1,MAX);
    public static final EnumProperty<CaddisContent.Bed> BED=EnumProperty.create("bed",CaddisContent.Bed.class);
    public static final BooleanProperty PLACED=BooleanProperty.create("placed");
    public static final IntegerProperty STORED_FLECKS=IntegerProperty.create("stored_flecks",0,MAX);
    private static final VoxelShape[] SHAPES={Block.column(16,0,1),Block.column(16,0,1),Block.column(16,0,1),Block.column(16,0,1)};

    public CaddisBlock(Properties properties) {
        super(properties,SHAPES);
        // A boolean property's first value is true: the world's case is natural, so the default must say so.
        registerDefaultState(defaultBlockState().setValue(PLACED,false).setValue(STORED_FLECKS,0));
    }
    @Override IntegerProperty count() {return TUBES;}

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(BED,PLACED,STORED_FLECKS);
    }

    /** A placed case wears the look of the ground it is laid on and is marked placed; one laid onto a cell of cases deepens it. */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var state=super.getStateForPlacement(context);
        if(state==null) return null;
        var level=context.getLevel();
        return placed(state,level.getBlockState(context.getClickedPos()),level.getBlockState(context.getClickedPos().below()),
                CaddisGold.marked(context.getItemInHand()));
    }

    /** The state a player's case takes: {@code laid} (count and water from {@link CountedLitterBlock}), the bed look of the cell it deepens
     *  or of the ground {@code below}, and {@link #PLACED} true. Ground that is no host bed gives the sand look. */
    static BlockState placed(BlockState laid,BlockState existing,BlockState below,boolean flecked) {
        boolean same=existing.is(laid.getBlock());
        var bed=same?existing.getValue(BED):CaddisContent.bedOf(below);
        // Stacking onto a legacy natural cell must not turn its tubes into collectible items.
        if(same&&!existing.getValue(PLACED)) laid=laid.setValue(TUBES,1);
        int stored=same&&existing.getValue(PLACED)
                ?Math.min(existing.getValue(TUBES),existing.getValue(STORED_FLECKS)):0;
        return laid.setValue(BED,bed==null?CaddisContent.Bed.SAND:bed).setValue(PLACED,true)
                .setValue(STORED_FLECKS,Math.min(laid.getValue(TUBES),stored+(flecked?1:0)));
    }

    /** Templates supply the destination fluid only when applying waterlogging. */
    public static BlockState templateState(BlockState state, @Nullable FluidState destination) {
        if(state.getValue(PLACED)) return state;
        boolean wet=state.getValue(WATERLOGGED)||(destination!=null&&destination.isSourceOfType(Fluids.WATER));
        return (wet?Blocks.WATER:Blocks.AIR).defaultBlockState();
    }

    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder params) {
        return CaddisGold.drops(state,()->super.getDrops(state,params));
    }

    /** A natural case that has lost its water (a bucket, a sponge) pops: it is a thing of the bed of a stream. */
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(!state.getValue(PLACED)&&!state.getValue(WATERLOGGED)) return Blocks.AIR.defaultBlockState();
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    @Override protected boolean isRandomlyTicking(BlockState state) {return false;}

    @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean includeData) {
        return ItemStack.EMPTY;
    }
}
