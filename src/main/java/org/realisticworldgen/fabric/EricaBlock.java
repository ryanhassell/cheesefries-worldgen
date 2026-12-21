package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** The four heath species keep their distinct shapes and colours at every age.
 *  Fire takes the top and leaves the burl ({@link FynbosCycle#burn}). */
public final class EricaBlock extends FynbosPlantBlock {
    /** Which heath: 0 the pink bush, 1 the red fire heath, 2 the white wand heath, 3 the yellow mound. */
    public static final IntegerProperty KIND=IntegerProperty.create("kind",0,3);
    public EricaBlock(Properties properties) {
        super(properties,true);
        registerDefaultState(defaultBlockState().setValue(KIND,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        super.createBlockStateDefinition(builder);builder.add(KIND);
    }
}
