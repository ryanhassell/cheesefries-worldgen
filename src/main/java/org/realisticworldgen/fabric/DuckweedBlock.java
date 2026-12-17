package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Duckweed: a skin of tiny floating plants on calm, sheltered river water. It stands on water exactly as a lily pad does
 *  (the same survival rule, copied from LilyPadBlock), but it is only a film: flatter than a pad, and a boat slides
 *  through it rather than breaking it.
 *
 *  <p>It is alive (RIVER-LIFE 3.9, RL-11). {@link #SHELTER} is the shelter class of the water it was set on, 0 to 3, kept in
 *  the block state because recomputing it from the margins at every tick was rejected; on a random tick the film reads
 *  the current under it, washes out where the current is too brisk for its shelter and creeps into calm natural water
 *  beside it in the warm season. The rules themselves are {@link DuckweedLife}'s.</p> */
public final class DuckweedBlock extends VegetationBlock {
    /** The shelter class of the water, 0 (open) to 3 (the most sheltered); old worlds and placed duckweed read 2. */
    public static final IntegerProperty SHELTER=IntegerProperty.create("shelter",0,3);
    private static final VoxelShape SHAPE=Block.column(16.0,0.0,0.5);
    public DuckweedBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SHELTER,DuckweedLife.DEFAULT_SHELTER));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(SHELTER);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {
        return (level.getFluidState(pos).is(FluidTags.SUPPORTS_LILY_PAD)||state.is(BlockTags.SUPPORTS_LILY_PAD))
                &&level.getFluidState(pos.above()).is(Fluids.EMPTY);
    }

    /** The speed of the water under a film block, blocks per tick (0 off a river channel). */
    static double speedUnder(BlockGetter level,BlockPos pos) {
        Vec3 v=RiverFlow.velocity(level,pos.below());
        return v==null?0:Math.hypot(v.x,v.z);
    }

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        int shelter=state.getValue(SHELTER);
        double speed=speedUnder(level,pos);
        float temperature=level.getBiome(pos).value().getBaseTemperature();
        float phase=org.realisticworldgen.fabric.season.Seasons.localPhase(level,pos);
        switch(DuckweedLife.decide(speed,shelter,phase,temperature,random::nextInt)) {
            case WASH -> wash(state,level,pos,random);
            case SPREAD -> spread(level,pos,shelter,random);
            case NONE -> {}
        }
    }

    /** The film goes: no water changes, a few crumbs of it drift off downstream. */
    private void wash(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        Vec3 v=RiverFlow.velocity(level,pos.below());
        level.removeBlock(pos,false);
        double dx=v==null?0:v.x,dz=v==null?0:v.z;
        for(int i=0;i<4;i++)
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,state),
                    pos.getX()+random.nextDouble(),pos.getY()+.05,pos.getZ()+random.nextDouble(),0,dx,0,dz,1.0);
    }

    /** One random horizontal neighbour, if it is calm natural water in a quiet chunk and not already thick with film. */
    private void spread(ServerLevel level,BlockPos pos,int shelter,RandomSource random) {
        Direction way=Direction.Plane.HORIZONTAL.getRandomDirection(random);
        BlockPos to=pos.relative(way);
        if(!level.hasChunkAt(to)||!level.getBlockState(to).isAir()) return;
        if(!level.getFluidState(to.below()).isSourceOfType(Fluids.WATER)) return;
        boolean river=RiverFlow.sampleColumn(level,to.getX(),to.getZ())!=null;
        boolean standing=DuckweedLife.STANDING.at(level,to.below());
        long inhabited=level.getChunkAt(to).getInhabitedTime();
        if(!DuckweedLife.mayColonise(speedUnder(level,to),shelter,filmInNine(level,to),
                DuckweedLife.natural(river,standing),inhabited)) return;
        BlockState film=defaultBlockState().setValue(SHELTER,shelter);
        if(film.canSurvive(level,to)) level.setBlock(to,film,Block.UPDATE_ALL);
    }

    /** Duckweed among the nine cells round a point (the point included); an unloaded cell counts as none and is not loaded. */
    private static int filmInNine(ServerLevel level,BlockPos centre) {
        int n=0;
        for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
            BlockPos at=centre.offset(dx,0,dz);
            if(level.hasChunkAt(at)&&level.getBlockState(at).getBlock() instanceof DuckweedBlock) n++;
        }
        return n;
    }
}
