package org.realisticworldgen.client.clouds;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.Heights;

/**
 * Read the highest free Y from the motion-blocking, non-leaf heightmap for {@link GroundSnapshot}.
 * Runs on the render thread and never loads, promotes or generates chunks. Unloaded chunks return
 * {@link GroundSnapshot.ChunkHeights#MISSING}.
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
