package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.fabric.RainPuddlePolicy;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

/** Share the server's horizontal sample, site elevation and refresh interval. Owned by the client thread. */
final class ClientRainColumns {
    interface Reader {
        WeatherSample at(int x, int z, int ground);
    }

    private final Long2ObjectOpenHashMap<AtmosphereWeatherAdapter.Column> columns = new Long2ObjectOpenHashMap<>();
    private long source, generation, bucket;

    static int centre(int block) {
        return (block & ~15) + 8;
    }

    Biome.Precipitation phase(long source, long generation, long game, BlockPos pos, int ground, Reader reader) {
        return AtmosphereWeatherAdapter.phase(column(source, generation, game, pos, ground, reader));
    }

    // Impacts use the same sample as the block phase, including at packet and chunk edges.
    // SampleAt already applied health, stale and introduction fades.
    boolean impact(AtmosphereNow now, long game, BlockPos pos, boolean pool, int ground, Reader reader) {
        if (now.holding() || now.jumpBlend() != 0 || !(now.staleFactor() > 0)
                || !CameraRain.covered(now, pos.getX() + .5, pos.getZ() + .5)) return false;
        var c = column(now.sourceId(), now.generation(), game, pos, ground, reader);
        return pool ? RainPuddlePolicy.forms(c.rain(), c.snow(), true, true, true)
                : AtmosphereWeatherAdapter.phase(c) == Biome.Precipitation.RAIN;
    }

    private AtmosphereWeatherAdapter.Column column(long source, long generation, long game, BlockPos pos, int ground, Reader reader) {
        long bucket = Math.floorDiv(game, AtmosphereWeatherAdapter.CACHE_TICKS);
        if (this.bucket != bucket || this.source != source || this.generation != generation) {
            clear();
            this.bucket = bucket;
            this.source = source;
            this.generation = generation;
        }
        int x = centre(pos.getX()), z = centre(pos.getZ());
        long key = AtmosphereWeatherAdapter.columnKey(pos, ground);
        var column = columns.get(key);
        if (column == null) {
            column = AtmosphereWeatherAdapter.columnOf(reader.at(x, z, ground), 1);
            columns.put(key, column);
        }
        return column;
    }

    void clear() {
        columns.clear();
    }
}
