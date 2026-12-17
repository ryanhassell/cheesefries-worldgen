package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

/** Stairs that age. */
public class AgeingStairBlock<T extends Enum<T>> extends StairBlock implements AgeingBlock<T> {
    private final AgeingMetal<T> metal;private final T age;
    public AgeingStairBlock(AgeingMetal<T> metal,T age,BlockState base,BlockBehaviour.Properties properties) {super(base,properties);this.metal=metal;this.age=age;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {changeOverTime(state,level,pos,random);}
    @Override protected boolean isRandomlyTicking(BlockState state) {return AgeingSet.nextBlock(this).isPresent();}
    @Override public T getAge() {return age;}
    @Override public AgeingMetal<T> metal() {return metal;}
}
