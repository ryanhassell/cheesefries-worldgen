package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** R392. The heaths, which are the half of "more different species on a hillside than a forest holds" that a player can
 *  actually see. The Cape has some seven hundred ericas; this block carries four of them as {@link #KIND}, and they are
 *  four SHAPES before they are four colours -- the rounded pink bush flowering all over, the open fire heath with its
 *  crimson clusters at the tips of a few wiry stems, the tall narrow white wand heath, and the low spreading yellow
 *  mound -- so that one square metre of a young or mature stand shows several plants that are plainly not the same
 *  plant. In an overgrown stand they are one grey leggy thing, because senescence is what takes the difference away.
 *
 *  A sprouter, like every erica here: the fire takes the top and leaves the burl ({@link FynbosCycle#burn}). */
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
