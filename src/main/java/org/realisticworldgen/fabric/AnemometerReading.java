package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.AtmosCells;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.ConvectiveCell;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Function;

/** WeatherSample holds east/south components and a separate, additive gust in metres per second. */
record AnemometerReading(Status status, double speed, double peak, String heading, boolean freezingRain,
                           boolean stormNearing) {
    enum Status { LIVE, STALE, UNAVAILABLE }
    static final AnemometerReading UNAVAILABLE = new AnemometerReading(Status.UNAVAILABLE, 0, 0, "", false, false);
    static final AnemometerReading STALE = new AnemometerReading(Status.STALE, 0, 0, "", false, false);
    private static final String[] TOWARD = {"n", "ne", "e", "se", "s", "sw", "w", "nw"};

    static AnemometerReading read(AtmosphereService.AtmosphereSnapshot snapshot, long tick, long pending,
                                  Function<AtmosphereWeatherAdapter.FramePair, WeatherSample> sampler) {
        return read(snapshot, tick, pending, sampler, false, 0, 0);
    }

    static AnemometerReading read(AtmosphereService.AtmosphereSnapshot snapshot, long tick, long pending,
                                  Function<AtmosphereWeatherAdapter.FramePair, WeatherSample> sampler,
                                  boolean warnings, double x, double z) {
        if (snapshot == null || snapshot.frameA() == null || snapshot.frameB() == null) return UNAVAILABLE;
        if (pending != 0 || !ThermometerSpells.live(snapshot, tick)) return STALE;
        var pair = AtmosphereWeatherAdapter.framesAt(snapshot, tick);
        if (pair == null || pair.held()) return STALE;
        var sample = sampler.apply(pair);
        var wind = of(sample);
        if (!warnings || wind.status != Status.LIVE || wind.freezingRain || wind.speed < .05
                || !approaching(pair, sample, x, z)) return wind;
        return new AnemometerReading(Status.LIVE, wind.speed, wind.peak, wind.heading, false, true);
    }

    // Only on request, in local storm outflow under a charged tower. Match the station's
    // nearest shaft in the same published frames, never infer travel from the surface wind.
    private static boolean approaching(AtmosphereWeatherAdapter.FramePair pair, WeatherSample s, double x, double z) {
        final double horizon = 120; // seconds of weather time, not a promised arrival
        double eta = s.nearestCoreEtaTicks / WeatherSampler.TICKS_PER_SECOND;
        if (!(s.coldPool > 0 && s.lightningPotential >= .45f && s.nearestCellId != 0
                && s.nearestCoreBlocks > 0 && eta > 0 && eta <= horizon)) return false;
        var cells = new ArrayList<CellView>();
        WeatherSampler.cells(pair.a(), pair.b(), x, z, 1.5 * AtmosCells.R_MAX, pair.tick(), cells);
        for (var c : cells) {
            if (c.id != s.nearestCellId || c.stage != ConvectiveCell.Stage.MATURE.ordinal()
                    || (c.kind != ConvectiveCell.Kind.THUNDER.ordinal() && c.kind != ConvectiveCell.Kind.SUPERCELL.ordinal())
                    || c.coreRate <= 0 || c.flashPerMin <= 0 || c.ringStrength <= AtmosCells.RING_GONE) continue;
            // ETA uses radial closing speed. A glancing pass can have a positive ETA
            // yet miss the station. Test closest approach along the published track.
            double speed2 = (double)c.vx * c.vx + (double)c.vz * c.vz;
            if (speed2 == 0) return false;
            double range = s.nearestCoreBlocks + (double)c.r;
            double closing = s.nearestCoreBlocks / eta;
            double t = Math.min(horizon, range * closing / speed2);
            return range * range - 2 * range * closing * t + speed2 * t * t < (double)c.r * c.r;
        }
        return false;
    }

    static AnemometerReading of(WeatherSample sample) {
        if (sample == null || !Float.isFinite(sample.windX) || !Float.isFinite(sample.windZ)
                || !Float.isFinite(sample.gust) || sample.gust < 0) return UNAVAILABLE;
        double speed = Math.hypot(sample.windX, sample.windZ);
        int octant = (int)Math.round(Math.atan2(sample.windX, -sample.windZ) * 4 / Math.PI);
        String heading = speed < .05 ? "calm" : TOWARD[Math.floorMod(octant, 8)];
        // Use the Globe's instantaneous outdoor class, but only when this column actually
        // shows rain. A freezing component can persist under flakes or below the wet threshold.
        boolean freezingRain = sample.freezingRain > 0
                && sample.rainIntensity > AtmosphereWeatherAdapter.PHASE_MIN
                && sample.rainIntensity >= sample.snowIntensity
                && AtmosphereWeatherAdapter.candidate(AtmosphereWeatherAdapter.natural(sample, 1), 0, null)
                        == WeatherEventState.Kind.FREEZING_RAIN;
        return new AnemometerReading(Status.LIVE, speed, speed + sample.gust, heading, freezingRain, false);
    }

    // Calm live air gives 1. Two m/s per step, saturating at 28 m/s. A dead feed always gives 0.
    int signal() { return status == Status.LIVE ? 1 + (int)Math.min(14, peak / 2) : 0; }
    String windText() { return String.format(Locale.ROOT, "%.1f", speed); }
    String peakText() { return String.format(Locale.ROOT, "%.1f", peak); }
}
