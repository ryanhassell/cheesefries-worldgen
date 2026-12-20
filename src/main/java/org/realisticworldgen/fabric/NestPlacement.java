package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Shared by nest selection and the final placement checks. Vanilla replaceable cells include
 *  fluids, invisible lights and structure voids. Only a snag may grow through natural leaves. */
public final class NestPlacement {
    private NestPlacement() {}

    public static boolean protectedBlock(BlockState state) {
        return state.hasBlockEntity()||state.is(Blocks.STRUCTURE_VOID)||state.is(EruptionWritesLevel.PLAYER_BUILT)
                ||state.hasProperty(BlockStateProperties.PERSISTENT)&&state.getValue(BlockStateProperties.PERSISTENT);
    }

    public static boolean open(BlockGetter level,BlockPos pos,BlockState state,boolean snag) {
        if(state.isAir()) return true;
        if(!state.canBeReplaced()&&!(snag&&state.is(BlockTags.LEAVES))) return false;
        return state.getFluidState().isEmpty()&&state.getDestroySpeed(level,pos)>=0&&!protectedBlock(state);
    }
}
