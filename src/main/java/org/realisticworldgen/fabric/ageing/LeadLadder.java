package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;

/** MU-17. Lead dulls anywhere. Only wet dull lead develops a white bloom naturally. */
public final class LeadLadder {
    private LeadLadder() {}

    public enum Stage { BRIGHT, DULL, BLOOM }

    static boolean canAge(LevelReader level, BlockPos pos, int stage) {
        if (stage == Stage.BRIGHT.ordinal()) return true;
        if (stage != Stage.DULL.ordinal()) return false;
        // Called after the ordinary random tick gate. Include waterlogged slabs and stairs.
        if (level.getFluidState(pos).is(FluidTags.WATER)) return true;
        for (Direction face : Direction.values()) {
            BlockPos next = pos.relative(face);
            if (level.hasChunkAt(next) && level.getFluidState(next).is(FluidTags.WATER)) return true;
        }
        return level instanceof Level world && world.isRainingAt(pos.above());
    }

    static AgeingSet<Stage> build() {
        return AgeingSet.build(AgeingMetals.LEAD, (stage, shape, waxed) ->
                BlockBehaviour.Properties.ofFullCopy((shape == AgeShape.BLOCK
                        ? Blocks.COPPER_BLOCK : Blocks.CUT_COPPER).weathering().unaffected()));
    }
}
