package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** Old natural cases occupy a fluid cell above the bed. Never rewrite the mineral host or panning ledger. */
final class RetiredCases {
    private RetiredCases() {}

    static void register() {
        // A saved 26.3 chunk completing biome retrogen also arrives as generated.
        // Use the section palette and PLACED flag to identify the retired overlays.
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> uncover(chunk));
    }

    private static boolean natural(BlockState state) {
        return state.getBlock() instanceof CaddisBlock && !state.getValue(CaddisBlock.PLACED);
    }

    // Before the first client snapshot, write only to this loaded chunk. No drops or neighbor chunk requests.
    static void uncover(LevelChunk chunk) {
        var sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            var section = sections[i];
            if (section.hasOnlyAir() || !section.maybeHas(RetiredCases::natural)) continue;
            int minX = chunk.getPos().getMinBlockX(), minZ = chunk.getPos().getMinBlockZ();
            int minY = chunk.getSectionYFromSectionIndex(i) << 4;
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                var state = section.getBlockState(x, y, z);
                if (!natural(state)) continue;
                var pos = new BlockPos(minX + x, minY + y, minZ + z);
                chunk.setBlockState(pos, state.getFluidState().createLegacyBlock(), Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS);
            }
        }
    }
}
