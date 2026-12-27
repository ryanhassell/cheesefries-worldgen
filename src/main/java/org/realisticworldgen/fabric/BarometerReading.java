package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** Sea-level pressure as published by the atmosphere, independent of mounting height. */
record BarometerReading(float hPa, Trend trend) {
    enum Trend { FALLING, STEADY, RISING, STALE, UNAVAILABLE }

    static final BarometerReading UNAVAILABLE = new BarometerReading(Float.NaN, Trend.UNAVAILABLE);
    static final BarometerReading STALE = new BarometerReading(Float.NaN, Trend.STALE);
    static final int MID = 5;
    static final int MAX = 10;

    static BarometerReading of(WeatherSample sample) {
        if (sample == null || !Float.isFinite(sample.pressureHpa) || sample.pressureHpa < 800
                || sample.pressureHpa > 1200 || !Float.isFinite(sample.tendencyHpaPerMin)) return UNAVAILABLE;
        return measured(sample.pressureHpa, sample.tendencyHpaPerMin);
    }

    private static BarometerReading measured(float pressure, double rate) {
        return new BarometerReading(pressure,
                rate < -.05f ? Trend.FALLING : rate > .05f ? Trend.RISING : Trend.STEADY);
    }

    boolean live() { return Float.isFinite(hPa); }

    String formatted() { return String.format(Locale.ROOT, "%.1f", hPa); }

    // Two hPa per division, centred on standard sea-level pressure.
    int dial() {
        return live() ? Math.clamp(MID + Math.round((hPa - 1013.25f) / 2), 0, MAX) : MID;
    }

    static int signal(boolean live, int dial) { return live ? dial + 1 : 0; }

    /** One small cache per server level. No retained world, sample, grid or weather frames. */
    static final class Cache {
        private static final int LIMIT = 128;
        private final Map<Long, BarometerReading> readings = new HashMap<>();
        private final Map<Long, BarometerReading> inspections = new HashMap<>();
        private long source, step, bucket;

        // Only a player checking the dial needs a trend. The regional tendency omits the
        // vortex deficit included in the displayed hPa. Compare the same station at both
        // published endpoints, independent of click history, mounting height and terrain.
        BarometerReading inspect(AtmosphereService.AtmosphereSnapshot snapshot, long tick, long pending,
                                 long chunk, Function<AtmosphereWeatherAdapter.FramePair, WeatherSample> sampler) {
            var current = read(snapshot, tick, pending, chunk, sampler);
            if (!current.live()) return current;
            var existing = inspections.get(chunk);
            if (existing != null) return existing;
            var pair = AtmosphereWeatherAdapter.framesAt(snapshot, tick);
            var a = pair.a();
            var b = pair.b();
            if (a.vortices().length != 0 || b.vortices().length != 0) {
                int x = BlockPos.getX(chunk), z = BlockPos.getZ(chunk);
                var sample = WeatherSampler.sample(a, b, x, 0, z, Double.NaN, a.tick(), null);
                float start = sample.pressureHpa;
                WeatherSampler.sample(a, b, x, 0, z, Double.NaN, b.tick(), sample);
                current = measured(current.hPa(), (sample.pressureHpa - start) * 1_200.0 / (b.tick() - a.tick()));
            }
            if (inspections.size() < LIMIT) inspections.put(chunk, current);
            return current;
        }

        BarometerReading read(AtmosphereService.AtmosphereSnapshot snapshot, long tick, long pending,
                              long chunk, Function<AtmosphereWeatherAdapter.FramePair, WeatherSample> sampler) {
            if (snapshot == null || snapshot.frameA() == null || snapshot.frameB() == null) return UNAVAILABLE;
            if (pending != 0 || !ThermometerSpells.live(snapshot, tick)) return STALE;
            var pair = AtmosphereWeatherAdapter.framesAt(snapshot, tick);
            if (pair == null || pair.held()) return STALE;
            long now = Math.floorDiv(tick, AtmosphereWeatherAdapter.CACHE_TICKS);
            if (source != pair.a().sourceId() || step != pair.a().step() || bucket != now) {
                readings.clear();
                inspections.clear();
                source = pair.a().sourceId();
                step = pair.a().step();
                bucket = now;
            }
            var existing = readings.get(chunk);
            if (existing != null) return existing;
            var reading = of(sampler.apply(pair));
            if (readings.size() < LIMIT && reading.live()) readings.put(chunk, reading);
            return reading;
        }
    }
}
