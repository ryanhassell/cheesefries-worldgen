package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.ChangeOverTimeBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Optional;

/** What the full, slab and stairs classes share. {@code getNextState} is replaced, as the design requires: the trigger is asked
 *  first, then either the flat roll or vanilla's own neighbour scan (the interface's default) runs. */
public interface AgeingBlock<T extends Enum<T>> extends ChangeOverTimeBlock<T> {
    AgeingMetal<T> metal();

    @Override default Optional<BlockState> getNext(BlockState state) {
        return AgeingSet.nextBlock(state.getBlock()).map(next->next.withPropertiesOf(state));
    }
    @Override default float getChanceModifier() {return 1f;}

    @Override default Optional<BlockState> getNextState(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var m=metal();int stage=getAge().ordinal();
        return switch(AgeingRules.decide(m.rule(),stage,m.stageCount(),m.trigger().holds(level,pos,stage),random.nextFloat(),m.flatChance())) {
            case ADVANCE->getNext(state);
            case VANILLA->ChangeOverTimeBlock.super.getNextState(state,level,pos,random);
            case NONE->Optional.empty();
        };
    }
}
