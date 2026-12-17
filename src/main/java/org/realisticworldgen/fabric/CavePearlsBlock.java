package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.VoxelShape;

/** DECO-BLOCKS DB-2 (design 2.5). One to four cave pearls: the small calcite spheres that roll in the shallow drip pool under a
 *  calcite stalactite. The same count block as {@link LoosePebblesBlock}, with its own property name and shapes. A cave pearl
 *  lies in water, so the world lays it waterlogged (DB-8): the block keeps the pool's water source, which is why the cave
 *  dressing's water-protection rule has one stated exception for it. */
public final class CavePearlsBlock extends CountedLitterBlock {
    public static final IntegerProperty PEARLS=IntegerProperty.create("pearls",1,MAX);
    private static final VoxelShape[] SHAPES={Block.column(16,0,1),Block.column(16,0,1),Block.column(16,0,2),Block.column(16,0,2)};

    public CavePearlsBlock(Properties properties) {super(properties,SHAPES);}
    @Override IntegerProperty count() {return PEARLS;}
}
