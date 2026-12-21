package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.wood.WoodIndex;

/** One pre-snapshot section walk for the wood index and old river overlays. */
public final class LoadedChunkBlocks {
    private LoadedChunkBlocks() {}

    private static boolean naturalCase(BlockState state) {
        return state.getBlock() instanceof CaddisBlock && !state.getValue(CaddisBlock.PLACED);
    }

    public static void onLoad(ServerLevel level, LevelChunk chunk, boolean generated) {
        // A saved 26.3 chunk completing biome retrogen also arrives as generated.
        // Global palettes always answer maybeHas positively. Never scan those twice.
        var sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            var section = sections[i];
            if (section == null || section.hasOnlyAir()
                    || !section.maybeHas(s -> WoodIndex.kindOf(s) != null || naturalCase(s))) continue;
            int minX = chunk.getPos().getMinBlockX(), minZ = chunk.getPos().getMinBlockZ();
            int minY = chunk.getSectionYFromSectionIndex(i) << 4;
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                var state = section.getBlockState(x, y, z);
                var kind = WoodIndex.kindOf(state);
                if (kind == null && !naturalCase(state)) continue;
                var pos = new BlockPos(minX + x, minY + y, minZ + z);
                if (kind != null) {
                    WoodIndex.placed(level, pos, kind);
                } else {
                    // Only the old overlay, never the host, placed tubes or panning ledger.
                    chunk.setBlockState(pos, state.getFluidState().createLegacyBlock(),
                            Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS);
                }
            }
        }
    }
}
