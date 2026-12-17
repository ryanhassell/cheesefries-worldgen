package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FlowingFluid;

/** Public native liquid block for still and flowing mercury states. */
public final class MercuryLiquidBlock extends LiquidBlock {
    public MercuryLiquidBlock(FlowingFluid fluid,BlockBehaviour.Properties properties){super(fluid,properties);}
}
