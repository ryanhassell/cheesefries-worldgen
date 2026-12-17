package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.MultifaceBlock;

/** RL-37a (ROCKS-7, first half). River algae: the green film of filamentous algae that grows on a rock the current runs
 *  over, laid face by face on the faces of a boulder or a bed that stand in water, like glow lichen laid on stone (vanilla's
 *  multiface block, without the spreading). It is {@code MultifaceBlock}'s own waterlogging that matters here: a film
 *  under the surface stands in a water cell, so the cell keeps its water. It has no collision and no light, breaks at once
 *  when a hand or a current's debris touches it, and leaves nothing unless shears or silk touch lift it a face at a time.
 *  Nothing places it yet: RL-37b lays it on the rock bodies. */
public final class RiverAlgaeBlock extends MultifaceBlock {
    public RiverAlgaeBlock(Properties properties) {super(properties);}
}
