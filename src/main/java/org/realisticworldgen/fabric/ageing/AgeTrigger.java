package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;

/** The condition a ladder puts on leaving a stage (sky above for bronze green, sulfur near for silver). Asked from
 *  {@code getNextState}, after the gate, so a scan here runs about once per 20 minutes per block. */
@FunctionalInterface
public interface AgeTrigger {
    /** True when a block at {@code stage} (the enum ordinal it is leaving) may move on. */
    boolean holds(LevelReader level,BlockPos pos,int stage);
    AgeTrigger ALWAYS=(level,pos,stage)->true;
}
