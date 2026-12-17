package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

/** A slab that ages. */
public class AgeingSlabBlock<T extends Enum<T>> extends SlabBlock implements AgeingBlock<T> {
    private final AgeingMetal<T> metal;private final T age;
    public AgeingSlabBlock(AgeingMetal<T> metal,T age,BlockBehaviour.Properties properties) {super(properties);this.metal=metal;this.age=age;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {changeOverTime(state,level,pos,random);}
    @Override protected boolean isRandomlyTicking(BlockState state) {return AgeingSet.nextBlock(this).isPresent();}
    @Override public T getAge() {return age;}
    @Override public AgeingMetal<T> metal() {return metal;}
}
