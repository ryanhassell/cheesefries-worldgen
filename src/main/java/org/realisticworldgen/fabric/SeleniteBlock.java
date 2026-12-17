package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R209. Selenite: clear gypsum crystal, the substance of Naica's beams. Nothing vanilla is honest for it: amethyst is quartz,
 *  purple and chiming, and calcite is an opaque vein mineral that never grows as a beam. A pillar, because a crystal has a
 *  length: its striations run along whichever axis the beam it belongs to grew, and its end shows the section across the
 *  blade. Translucent, as its texture's alpha says, and it draws like glass: the faces between two selenite blocks are not
 *  drawn, so a beam of many blocks is one milky body rather than a stack of panes, and light and sky pass through it.
 *  Gypsum is soft (a fingernail scratches it), so it breaks fast and needs no tool, and it sounds like the calcite family
 *  it is mined with. Nothing spawns on it. */
public final class SeleniteBlock extends RotatedPillarBlock {
    public SeleniteBlock(Properties properties) {super(properties);}
    @Override protected boolean skipRendering(BlockState state,BlockState neighbor,Direction direction) {
        return neighbor.is(this)||super.skipRendering(state,neighbor,direction);
    }
    @Override protected VoxelShape getVisualShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos) {return 1;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}
}
