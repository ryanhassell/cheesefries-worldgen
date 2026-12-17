package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A quicksilver drip: a hanging bead of liquid silver on a one-texel thread, the end of the opal curtain over a quicksilver pool.
 *  It is a harmless picture (no item, no loot, no collision, breaks at a touch), hangs only under a sturdy face or under the tip of a
 *  downward speleothem, and from time to time lets a drop go: the client's {@code quicksilver_drop} particle, which falls to
 *  whatever is below and splashes there ({@link QuicksilverDropFall}). The texture is animated (swell, stretch, release) and shows
 *  no landing; the particle supplies it. */
public final class QuicksilverDripBlock extends Block {
    private static final VoxelShape SHAPE=Block.box(6,3,6,10,16,10);
    /** One call of animateTick in this many lets a drop go. */
    static final int DROP_ONE_IN=6;

    public QuicksilverDripBlock(Properties properties) {super(properties);}

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}

    /** A sturdy roof, or the tip of a speleothem pointing down. */
    static boolean hangsFrom(BlockState above,BlockGetter level,BlockPos abovePos) {
        if(above.isFaceSturdy(level,abovePos,Direction.DOWN)) return true;
        return above.getBlock() instanceof SpeleothemBlock&&above.getValue(SpeleothemBlock.TIP_DIRECTION)==Direction.DOWN
                &&above.getValue(SpeleothemBlock.THICKNESS)==SpeleothemThickness.TIP;
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        BlockPos above=pos.above();return hangsFrom(level.getBlockState(above),level,above);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==Direction.UP&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(random.nextInt(DROP_ONE_IN)!=0) return;
        level.addParticle(MercuryContent.QUICKSILVER_DROP,pos.getX()+.5,pos.getY()+QuicksilverDropFall.SPAWN_OFFSET,pos.getZ()+.5,0,0,0);
    }
}
