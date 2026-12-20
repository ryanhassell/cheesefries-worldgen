package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.Map;

/** R209. A selenite cluster: a few young gypsum blades grown from one spot on a crystal cave's rock, the smallest crystals of
 *  the chamber, drawn as a cross like vanilla's crystal buds. Its own class rather than vanilla's amethyst cluster, which
 *  chimes when struck and is an amethyst: this one is gypsum and is silent. It faces away from the face it grew on and
 *  breaks when that face is taken away; it can stand in water, as a flooded chamber's clusters did. */
public final class SeleniteClusterBlock extends Block implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    public static final EnumProperty<Direction> FACING=BlockStateProperties.FACING;
    private static final Map<Direction,VoxelShape> SHAPES=Shapes.rotateAll(Block.boxZ(10,16-8,16));
    public SeleniteClusterBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(WATERLOGGED,false).setValue(FACING,Direction.UP));
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPES.get(state.getValue(FACING));}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        Direction facing=state.getValue(FACING);BlockPos support=pos.relative(facing.getOpposite());
        // WN-C2: a cluster hung (facing down) as the tip of a chandelier chain also hangs from a gypsum blade or helictite
        return level.getBlockState(support).isFaceSturdy(level,support,facing)
                ||facing==Direction.DOWN&&level.getBlockState(support).getBlock() instanceof HangingCrystalBlock;
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return direction==state.getValue(FACING).getOpposite()&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
    /** Game time of the last chime a client heard from a chandelier tip: one per {@link #CHIME_COOLDOWN} ticks at most. */
    private static long lastChime=Long.MIN_VALUE/2;
    static final int CHIME_COOLDOWN=600,CHIME_RANGE=8;
    /** WN-C2, client only. A cluster hung as the tip of a chandelier chain (facing down, a gypsum blade or helictite above it) very
     *  rarely lets a soft amethyst chime ring when the player is within {@link #CHIME_RANGE} blocks; never more than one per
     *  {@link #CHIME_COOLDOWN} ticks (30 s) whatever the number of tips. Ordinary selenite clusters stay silent. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(state.getValue(FACING)!=Direction.DOWN||random.nextInt(900)!=0) return;
        if(!(level.getBlockState(pos.above()).getBlock() instanceof HangingCrystalBlock)) return;
        if(level.getGameTime()-lastChime<CHIME_COOLDOWN||level.getNearestPlayer(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5,CHIME_RANGE,false)==null) return;
        lastChime=level.getGameTime();
        level.playLocalSound(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5,SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.AMBIENT,.35F,.9F+.3F*random.nextFloat(),false);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(WATERLOGGED,context.getLevel().getFluidState(context.getClickedPos()).isSourceOfType(Fluids.WATER))
                .setValue(FACING,context.getClickedFace());
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));}
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {return state.rotate(mirror.getRotation(state.getValue(FACING)));}
    @Override protected FluidState getFluidState(BlockState state) {return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(WATERLOGGED,FACING);}
}
