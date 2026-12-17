package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;

/** R210. Hoar frost: feathers of ice grown straight out of moist air onto rock colder than freezing, where an ice cave's outside
 *  air comes in and where its pooled cold ends. Nothing vanilla is honest for it: snow falls and lies on floors, and packed or
 *  blue ice is a mass, while hoar frost is a skin of crystals on a roof or a wall. So it is its own block, laid face by face
 *  like glow lichen (vanilla's multiface block, without the spreading), falling away with the face it grew on. It breaks at a
 *  touch, gives itself only to silk touch, and sublimes by a bright lamp (block light over eleven), leaving nothing. */
public final class HoarFrostBlock extends MultifaceBlock {
    public HoarFrostBlock(Properties properties) {super(properties);}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(level.getBrightness(LightLayer.BLOCK,pos)>11) level.removeBlock(pos,false);
    }
}
