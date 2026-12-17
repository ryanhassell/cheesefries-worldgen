package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.Locale;

/** R213. Pointed halite: a salt stalactite, grown where brine seeping through a salt cave's roof dries as it drips, and the
 *  stubby salt stalagmite under one. Nothing vanilla is honest for it. Pointed dripstone has the form but is the wrong
 *  material: calcite from a limestone cave, tan and banded, that grows and drips water and lava and impales what falls on
 *  it; a salt stalactite is milky halite, knobbly where the salt dried in beads, and it grows only as long as the brine
 *  lasts. A column of halite blocks is a metre square. So it is its own block, drawn as a cross like pointed dripstone in two
 *  segments (a knobbly root and a point with a bead of brine), pointing down from the roof or, turned over, up from the floor.
 *  It needs what it grew on, the rock or the pointed halite above it (below it, pointing up), and drops when that goes. Salt
 *  is soft and brittle: it breaks fast, a pickaxe breaks it faster, and it gives itself to any tool. */
public final class PointedHaliteBlock extends Block {
    /** Which way it points: down from a roof, up from a floor. */
    public static final EnumProperty<Direction> POINTING=BlockStateProperties.VERTICAL_DIRECTION;
    /** Which segment this block is: the root it grew from, or the point. */
    public enum Thickness implements StringRepresentable {
        TIP,BASE;
        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }
    public static final EnumProperty<Thickness> THICKNESS=EnumProperty.create("thickness",Thickness.class);
    private static final VoxelShape TIP=Block.box(5,0,5,11,16,11),BASE=Block.box(3,0,3,13,16,13);
    public PointedHaliteBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(POINTING,Direction.DOWN).setValue(THICKNESS,Thickness.TIP));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(POINTING,THICKNESS);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(THICKNESS)==Thickness.TIP?TIP:BASE;
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        Direction pointing=state.getValue(POINTING);
        BlockPos support=pos.relative(pointing.getOpposite());
        BlockState held=level.getBlockState(support);
        return held.is(this)&&held.getValue(POINTING)==pointing||held.isFaceSturdy(level,support,pointing);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==state.getValue(POINTING).getOpposite()&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction pointing=context.getClickedFace()==Direction.DOWN?Direction.DOWN:Direction.UP;
        BlockState state=defaultBlockState().setValue(POINTING,pointing);
        return state.canSurvive(context.getLevel(),context.getClickedPos())?state:null;
    }
}
