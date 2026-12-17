package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** One colony per block, with no entity or server tick loop. */
public final class GlowWormBlock extends Block {
    public static final BooleanProperty TIP=BooleanProperty.create("tip");
    /** The segment fastened to the ceiling. A glow worm is a larva lying in a mucus tube along the rock, and its light
     *  is there, at the ceiling; the threads it lets down only carry that light, catching it in a few droplets. */
    public static final BooleanProperty ROOT=BooleanProperty.create("root");
    private static final VoxelShape SHAPE=Block.box(3,0,3,13,16,13);
    public GlowWormBlock(Properties properties) {
        super(properties);registerDefaultState(stateDefinition.any().setValue(TIP,true).setValue(ROOT,true));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(TIP,ROOT);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var pos=context.getClickedPos();
        if(!context.getLevel().getFluidState(pos).isEmpty()) return null;
        return defaultBlockState().setValue(TIP,!context.getLevel().getBlockState(pos.below()).is(this))
                .setValue(ROOT,!context.getLevel().getBlockState(pos.above()).is(this));
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var above=pos.above();var support=level.getBlockState(above);
        return support.is(this)||support.isFaceSturdy(level,above,Direction.DOWN);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,
                                               BlockPos pos,Direction direction,BlockPos neighborPos,
                                               BlockState neighbor,RandomSource random) {
        if(direction==Direction.UP) return canSurvive(state,level,pos)?state.setValue(ROOT,!neighbor.is(this))
                :Blocks.AIR.defaultBlockState();
        return direction==Direction.DOWN?state.setValue(TIP,!neighbor.is(this)):state;
    }
    /** Where each thread of the tip texture ends, as {texture column, texture row below its last texel}. */
    private static final int[][] THREAD_ENDS={{4,10},{8,14},{12,12}};
    /** Glow worms shed light the way a spore blossom sheds spores: a glowing drop falls from the end of a thread, and
     *  motes drift through the open passage beneath the colony. Vanilla's SporeBlossomBlock drops one particle at
     *  itself on every animation call and tries fourteen more at x and z within ten blocks and zero to nine blocks
     *  BELOW it, spawning each only where the block there is not a full collision block. The pattern is copied here;
     *  the rate is not. A spore blossom is a single block, but a colony hangs tens to hundreds of tips, and fourteen
     *  attempts a call from each would flood the particle limit and put more light in the air than on the ceiling. So
     *  each tip lets a drop form one call in four and makes one ambient attempt one call in three, over a field
     *  narrowed to fit a cave passage rather than an open lush cave: a colony of about twenty-five tips then makes
     *  roughly one spore blossom's worth. The drop is vanilla's water drip in the worms' colour, glowing as an
     *  obsidian tear does; the motes are the glow squid's. The block gives off no light at all -- its glow is drawn
     *  emissive by the cross_emissive model, the way an enderman's eyes are, so a passage stays dark around it. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(!state.getValue(TIP)) return;
        if(random.nextInt(4)==0) {
            // A cross model draws its texture on the block's two diagonals, so column u sits at (u, u) or (u, 1-u).
            var end=THREAD_ENDS[random.nextInt(THREAD_ENDS.length)];
            double u=(end[0]+.5)/16;
            level.addParticle(WorldgenContent.GLOW_WORM_DRIP_HANG,pos.getX()+u,pos.getY()+1-end[1]/16.,
                    pos.getZ()+(random.nextBoolean()?u:1-u),0,0,0);
        }
        if(random.nextInt(3)!=0) return;
        var mote=new BlockPos.MutableBlockPos(pos.getX()+Mth.nextInt(random,-5,5),pos.getY()-1-random.nextInt(8),
                pos.getZ()+Mth.nextInt(random,-5,5));
        if(!level.getBlockState(mote).isCollisionShapeFullBlock(level,mote))
            level.addParticle(ParticleTypes.GLOW,mote.getX()+random.nextDouble(),mote.getY()+random.nextDouble(),
                    mote.getZ()+random.nextDouble(),0,0,0);
    }
}
