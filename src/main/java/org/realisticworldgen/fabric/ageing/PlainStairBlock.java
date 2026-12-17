package org.realisticworldgen.fabric.ageing;

import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

/** Vanilla's StairBlock has a protected constructor (as do doors, trapdoors and bars), so a public subclass builds a stair for the
 *  waxed twins and for the shape helper. It adds nothing. */
public class PlainStairBlock extends StairBlock {
    public PlainStairBlock(BlockState base,BlockBehaviour.Properties properties) {super(base,properties);}
}
