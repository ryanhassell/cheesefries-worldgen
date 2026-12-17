package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class HangingCrystalBlock extends Block {
    private static final VoxelShape SHAPE=Block.column(12.0,4.0,16.0);
    /** The longest fall a drip is looked for over: a ballroom is at most 26 high. */
    static final int DRIP_REACH=28;
    private final boolean strand;
    public HangingCrystalBlock(Properties properties,boolean strand) {super(properties);this.strand=strand;}
    /** True for the helictite strand, false for the gypsum blade. */
    public boolean isStrand() {return strand;}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}

    /** Whether what is above can hold a piece up: a sturdy roof face or another hanging crystal. */
    static boolean holds(LevelReader level,BlockPos pos) {
        BlockPos support=pos.above();
        var above=level.getBlockState(support);
        return above.getBlock() instanceof HangingCrystalBlock||above.isFaceSturdy(level,support,Direction.DOWN);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {return holds(level,pos);}
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==Direction.UP&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }

    /** Client only. One call in 24 on the lowest piece of a chain (air below) with open water straight under it within
     *  {@link #DRIP_REACH}: a water drop forms at its tip. Nothing over dry floor ever drips. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(random.nextInt(24)!=0||!dripsOver(level,pos)) return;
        level.addParticle(ParticleTypes.DRIPPING_DRIPSTONE_WATER,pos.getX()+.5,pos.getY()+.1,pos.getZ()+.5,0,0,0);
    }

    /** The drip rule: the cell below is air and the first non-air cell under this column, within the reach, holds water. */
    static boolean dripsOver(Level level,BlockPos pos) {
        for(int i=1;i<=DRIP_REACH;i++) {
            var below=level.getBlockState(pos.below(i));
            if(i==1&&!below.isAir()) return false;
            if(below.isAir()) continue;
            return below.getFluidState().is(FluidTags.WATER);
        }
        return false;
    }
}
