package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.atmosphere.WeatherSample;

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
        float rate = sample.tendencyHpaPerMin;
        return new BarometerReading(sample.pressureHpa,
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
        private final Map<Long, BarometerReading> readings = new HashMap<>();
        private long source, step, bucket;

        BarometerReading read(AtmosphereService.AtmosphereSnapshot snapshot, long tick, long pending,
                              long chunk, Function<AtmosphereWeatherAdapter.FramePair, WeatherSample> sampler) {
            if (snapshot == null || snapshot.frameA() == null || snapshot.frameB() == null) return UNAVAILABLE;
            if (pending != 0 || !ThermometerSpells.live(snapshot, tick)) return STALE;
            var pair = AtmosphereWeatherAdapter.framesAt(snapshot, tick);
            if (pair == null || pair.held()) return STALE;
            long now = Math.floorDiv(tick, AtmosphereWeatherAdapter.CACHE_TICKS);
            if (source != pair.a().sourceId() || step != pair.a().step() || bucket != now) {
                readings.clear();
                source = pair.a().sourceId();
                step = pair.a().step();
                bucket = now;
            }
            var existing = readings.get(chunk);
            if (existing != null) return existing;
            var reading = of(sampler.apply(pair));
            if (readings.size() < 128 && reading.live()) readings.put(chunk, reading);
            return reading;
        }
    }
}
