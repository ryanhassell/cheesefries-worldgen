package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Locale;

public final class BulrushBlock extends VegetationBlock implements SimpleWaterloggedBlock {
    /** Which part of the plant a block is: the leafy foot, the bare stem of a tall plant, or the head. */
    public enum Part implements StringRepresentable {
        BOTTOM,MIDDLE,TOP;
        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }
    public static final EnumProperty<Part> PART=EnumProperty.create("part",Part.class);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    /** A plant's height in blocks: a foot and a head, or a foot, a stem and a head. */
    public static final int SHORTEST=2,TALLEST=3;
    /** Narrow and full height: a reed is a vertical thing and a player walks through a bed of it. The head's block is
     *  a little short of full, where the spikes end. */
    private static final VoxelShape STEM=Block.column(10.0,0.0,16.0),HEAD=Block.column(10.0,0.0,14.0);

    public BulrushBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PART,Part.BOTTOM).setValue(WATERLOGGED,Boolean.FALSE));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(PART,WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(PART)==Part.TOP?HEAD:STEM;
    }

    /** The part a plant {@code height} tall has at {@code index} blocks over its foot. */
    public static Part part(int index,int height) {return index<=0?Part.BOTTOM:index>=height-1?Part.TOP:Part.MIDDLE;}
    /** One part of a plant, waterlogged or not. */
    public BlockState state(Part part,boolean waterlogged) {return defaultBlockState().setValue(PART,part).setValue(WATERLOGGED,waterlogged);}

    /** A dry foot is replaceable, but clearing just that block strands its stem or head. */
    static boolean foot(BlockState state) {return state.hasProperty(PART)&&state.getValue(PART)==Part.BOTTOM;}

    /** The ground a reed roots in anywhere: the saturated fine ground of a pond's floor and margin. */
    static boolean wetGround(BlockState state) {
        return state.is(Blocks.MUD)||state.is(Blocks.MUDDY_MANGROVE_ROOTS)||state.is(WorldgenContent.GREY_MUD)||state.is(WorldgenContent.PEAT);
    }
    /** The mineral soils of a till plain, which a reed roots in only with water at its foot. */
    static boolean soil(BlockState state) {
        return state.is(Blocks.CLAY)||state.is(Blocks.DIRT)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.GRASS_BLOCK)
                ||state.is(Blocks.ROOTED_DIRT)||state.is(Blocks.PODZOL);
    }
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {return wetGround(state)||soil(state);}

    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        BlockPos below=pos.below();
        BlockState under=level.getBlockState(below);
        if(state.getValue(PART)!=Part.BOTTOM) {
            // A stem stands on the foot, a head on the foot or the stem: never on another head, never on anything else.
            return under.is(this)&&(under.getValue(PART)==Part.BOTTOM||state.getValue(PART)==Part.TOP&&under.getValue(PART)==Part.MIDDLE);
        }
        if(wetGround(under)) return true;
        if(!soil(under)) return false;
        if(state.getValue(WATERLOGGED)) return true;
        // Sugar cane's rule for water beside the ground it roots in, and beside the foot itself.
        boolean unknown=false;
        for(var side:Direction.Plane.HORIZONTAL) {
            var beside=below.relative(side);
            if(!SubBiomeDecoration.sideAvailable(level,below,beside)) {unknown=true;continue;}
            if(level.getFluidState(beside).isSourceOfType(Fluids.WATER)||level.getFluidState(beside.above()).isSourceOfType(Fluids.WATER)) return true;
        }
        // A missing bank cannot justify a new plant or disprove an existing one's support.
        return unknown&&level.getBlockState(pos).is(this);
    }

    /** The links that hold a plant together. A part whose support below is gone, or whose continuation above is gone,
     *  goes: DOWN is {@link #canSurvive}; UP is that a foot or a stem always has the plant going on over it. Returning
     *  air makes the level destroy the part (with its water left where it was waterlogged), which updates the next part
     *  in turn, so the whole plant goes together. */
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        if(direction==Direction.DOWN&&!state.canSurvive(level,pos)) return Blocks.AIR.defaultBlockState();
        if(direction==Direction.UP&&state.getValue(PART)!=Part.TOP&&!(neighbour.is(this)&&neighbour.getValue(PART)!=Part.BOTTOM))
            return Blocks.AIR.defaultBlockState();
        return state;
    }

    /** How tall a plant set down at {@code pos} stands: one block more than the water over its foot, and never less than
     *  two, so the head is always out of the water; zero where that is more than {@link #TALLEST} blocks. */
    static int heightFor(LevelReader level,BlockPos pos) {
        int depth=0;
        while(depth<=TALLEST&&level.getFluidState(pos.above(depth)).isSourceOfType(Fluids.WATER)) depth++;
        int height=Math.max(SHORTEST,depth+1);
        return height>TALLEST?0:height;
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var level=context.getLevel();var pos=context.getClickedPos();
        int height=heightFor(level,pos);
        if(height==0||pos.getY()+height-1>level.getMaxY()) return null;
        for(int i=1;i<height;i++) if(!level.getBlockState(pos.above(i)).canBeReplaced(context)) return null;
        return state(Part.BOTTOM,level.getFluidState(pos).isSourceOfType(Fluids.WATER));
    }
    /** The rest of the plant over the foot the item just placed, stem first, each part waterlogged where it stands in
     *  water, as {@code DoublePlantBlock} puts its upper half over its lower. */
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity by,ItemStack stack) {
        int height=Math.max(SHORTEST,heightFor(level,pos));
        for(int i=1;i<height;i++) {
            var at=pos.above(i);
            level.setBlock(at,state(part(i,height),level.getFluidState(at).isSourceOfType(Fluids.WATER)),3);
        }
    }
    /** A player who cannot drop items (creative) breaking a stem or a head takes the foot away first without its drop,
     *  as {@code DoublePlantBlock#preventDropFromBottomPart} does; otherwise the foot's own destruction, which the
     *  broken part sets off, drops the one bulrush the plant is worth. */
    @Override public BlockState playerWillDestroy(Level level,BlockPos pos,BlockState state,Player player) {
        if(!level.isClientSide()&&player.preventsBlockDrops()&&state.getValue(PART)!=Part.BOTTOM) {
            var foot=pos.below();
            for(int i=0;i<TALLEST&&level.getBlockState(foot).is(this)&&level.getBlockState(foot).getValue(PART)!=Part.BOTTOM;i++) foot=foot.below();
            var footState=level.getBlockState(foot);
            if(footState.is(this)&&footState.getValue(PART)==Part.BOTTOM) {
                level.setBlock(foot,footState.getValue(WATERLOGGED)?Blocks.WATER.defaultBlockState():Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_ALL|Block.UPDATE_SUPPRESS_DROPS);
                level.levelEvent(player,net.minecraft.world.level.block.LevelEvent.PARTICLES_DESTROY_BLOCK,foot,Block.getId(footState));
            }
        }
        return super.playerWillDestroy(level,pos,state,player);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    /** The seed the renderer picks a model variant by, keyed on the column alone, as the XZ offset already is. The
     *  blockstate gives every part the same four variants -- the plant turned by a quarter each time, and the head in
     *  its two drawings -- so every part of one plant picks the same one and the stems meet at the joints. */
    @Override protected long getSeed(BlockState state,BlockPos pos) {return net.minecraft.util.Mth.getSeed(pos.getX(),0,pos.getZ());}
}
