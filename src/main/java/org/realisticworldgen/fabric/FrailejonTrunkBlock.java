package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R254. The trunk of a frailejón (Espeletia), the plant that makes a páramo what it is. It is not wood and it is not a
 *  stem: it is the plant's OWN DEAD LEAVES, never shed, packed down round the living stem in a shaggy sleeve that keeps
 *  the night frost off it — which is why a frailejón can stand where nothing else with a trunk can, and why the trunk is
 *  a different thing from every trunk vanilla has. A log is a tree's wood and bamboo a grass's cane; neither is a column
 *  of a plant's own dead leaves (R225).
 *
 *  Eight texels across, it stands on the ground or on another length of itself, and falls the moment what holds it up is
 *  taken, so nothing of it can be left standing on air. */
public final class FrailejonTrunkBlock extends Block {
    private static final VoxelShape SHAPE=Block.column(8,0,16);
    public FrailejonTrunkBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}
    /** Anything a plant grows on — dirt, mud, moss, the grass blocks, and this mod's own peat and sphagnum, which is the
     *  ground a páramo mire actually is — or another length of trunk. */
    public static boolean roots(BlockState below) {
        return below.is(BlockTags.SUPPORTS_VEGETATION)||below.is(ParamoContent.FRAILEJON_TRUNK)
                ||below.is(WorldgenContent.PEAT)||below.is(WorldgenContent.SPHAGNUM_MOSS)||below.is(WorldgenContent.RED_SPHAGNUM);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {return roots(level.getBlockState(pos.below()));}
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
}
