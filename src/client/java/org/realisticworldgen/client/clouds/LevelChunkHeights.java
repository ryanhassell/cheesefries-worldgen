package org.realisticworldgen.client.clouds;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.Heights;

/**
 * The level side of {@link GroundSnapshot} (task CR10): the highest free Y of a loaded client chunk, read the same way as
 * {@code LoadedCloudTerrain} (the motion-blocking, non-leaf heightmap). Render thread only. It never loads, promotes or
 * generates a chunk: an unloaded chunk is {@link GroundSnapshot.ChunkHeights#MISSING}.
 */
public record LevelChunkHeights(ClientLevel level) implements GroundSnapshot.ChunkHeights {
    @Override
    public int highestFreeY(int chunkX, int chunkZ) {
        if (level == null) {
            return MISSING;
        }
        LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
        if (chunk == null) {
            return MISSING;
        }
        int highest = MISSING;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                highest = Math.max(highest, Heights.free(chunk, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z));
            }
        }
        return highest;
    }
}
