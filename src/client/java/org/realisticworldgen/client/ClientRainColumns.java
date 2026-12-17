package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

/** Mirror the server's chunk-centre sample and refresh interval. Owned by the client thread. */
final class ClientRainColumns {
    interface Reader {
        WeatherSample at(int x, int z);
    }

    private final Long2ObjectOpenHashMap<Biome.Precipitation> phases = new Long2ObjectOpenHashMap<>();
    private long source, generation, bucket;

    static int centre(int block) {
        return (block & ~15) + 8;
    }

    Biome.Precipitation phase(long source, long generation, long game, BlockPos pos, Reader reader) {
        long bucket = Math.floorDiv(game, AtmosphereWeatherAdapter.CACHE_TICKS);
        if (this.bucket != bucket || this.source != source || this.generation != generation) {
            clear();
            this.bucket = bucket;
            this.source = source;
            this.generation = generation;
        }
        int x = centre(pos.getX()), z = centre(pos.getZ());
        long key = BlockPos.asLong(x, 0, z);
        var phase = phases.get(key);
        if (phase == null) {
            phase = AtmosphereWeatherAdapter.phase(AtmosphereWeatherAdapter.columnOf(reader.at(x, z), 1));
            phases.put(key, phase);
        }
        return phase;
    }

    void clear() {
        phases.clear();
    }
}
