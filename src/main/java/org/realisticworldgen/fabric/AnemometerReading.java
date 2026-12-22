package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.atmosphere.WeatherSample;

import java.util.Locale;
import java.util.function.Function;

/** WeatherSample holds east/south components and a separate, additive gust in metres per second. */
record AnemometerReading(Status status, double speed, double peak, String heading) {
    enum Status { LIVE, STALE, UNAVAILABLE }
    static final AnemometerReading UNAVAILABLE = new AnemometerReading(Status.UNAVAILABLE, 0, 0, "");
    static final AnemometerReading STALE = new AnemometerReading(Status.STALE, 0, 0, "");
    private static final String[] TOWARD = {"n", "ne", "e", "se", "s", "sw", "w", "nw"};

    static AnemometerReading read(AtmosphereService.AtmosphereSnapshot snapshot, long tick, long pending,
                                  Function<AtmosphereWeatherAdapter.FramePair, WeatherSample> sampler) {
        if (snapshot == null || snapshot.frameA() == null || snapshot.frameB() == null) return UNAVAILABLE;
        if (pending != 0 || !ThermometerSpells.live(snapshot, tick)) return STALE;
        var pair = AtmosphereWeatherAdapter.framesAt(snapshot, tick);
        if (pair == null || pair.held()) return STALE;
        return of(sampler.apply(pair));
    }

    static AnemometerReading of(WeatherSample sample) {
        if (sample == null || !Float.isFinite(sample.windX) || !Float.isFinite(sample.windZ)
                || !Float.isFinite(sample.gust) || sample.gust < 0) return UNAVAILABLE;
        double speed = Math.hypot(sample.windX, sample.windZ);
        int octant = (int)Math.round(Math.atan2(sample.windX, -sample.windZ) * 4 / Math.PI);
        String heading = speed < .05 ? "calm" : TOWARD[Math.floorMod(octant, 8)];
        return new AnemometerReading(Status.LIVE, speed, speed + sample.gust, heading);
    }

    // Calm live air gives 1. Two m/s per step, saturating at 28 m/s. A dead feed always gives 0.
    int signal() { return status == Status.LIVE ? 1 + (int)Math.min(14, peak / 2) : 0; }
    String windText() { return String.format(Locale.ROOT, "%.1f", speed); }
    String peakText() { return String.format(Locale.ROOT, "%.1f", peak); }
}
