package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** DECO-BLOCKS DB-2 (design 2.5). One to four cave pearls: the small calcite spheres that roll in the shallow drip pool under a
 *  calcite stalactite. The same count block as {@link LoosePebblesBlock}, with its own property name and shapes. A cave pearl
 *  lies in water, so the world lays it waterlogged (DB-8): the block keeps the pool's water source, which is why the cave
 *  dressing's water-protection rule has one stated exception for it. */
public final class CavePearlsBlock extends CountedLitterBlock {
    public static final IntegerProperty PEARLS=IntegerProperty.create("pearls",1,MAX);
    private static final VoxelShape[] SHAPES={Block.column(16,0,1),Block.column(16,0,1),Block.column(16,0,2),Block.column(16,0,2)};

    // A full tile catches empty water, while the thin dry outline misses the crowns from a swimmer's eye.
    // Centre on the union of the four model rotations with at least one texel of aiming margin.
    private static final VoxelShape[] SUBMERGED={
        Block.column(8,0,2),Block.column(8,0,3),Block.column(8,0,3),Block.column(10,0,3)
    };

    static VoxelShape submergedOutline(int pearls) {return SUBMERGED[pearls-1];}

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(WATERLOGGED) ? submergedOutline(state.getValue(PEARLS)) : super.getShape(state,level,pos,context);
    }

    public CavePearlsBlock(Properties properties) {super(properties,SHAPES);}
    @Override IntegerProperty count() {return PEARLS;}
}
