package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.client.season.SeasonClientClock;
import org.realisticworldgen.client.season.SeasonClientField;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.fabric.season.SeasonClockPackets;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.season.SeasonLaws;
import org.realisticworldgen.planet.season.SeasonWindow;

/** Local observations only. The public atlas strips the climate scalars and the map radar has no thermometer. */
final class PlanetMapClimate {
    private AtmosphereNow last;
    private int lastX, lastY, lastZ;
    record Reading(String local, String phase) {}
    private static final Reading EMPTY = new Reading("", "");
    private Reading lastReading;

    Reading hover(ClientLevel level, int side, AtlasSample sample, int x, int z) {
        var window = SeasonClientField.windowFor(level.dimension().identifier());
        String season = season(window, SeasonClientClock.state(), level.getGameTime(), side, x, z);
        Reading reading = AtmosphereFacade.active(level) && AtmosphereView.healthFade() >= 1
                ? observe(AtmosphereView.player(), side, sample, x, z) : EMPTY;
        if (season.isEmpty()) return reading;
        String text = reading.local().isEmpty() ? season : reading.local() + "  " + season;
        return new Reading(text, reading.phase());
    }

    static String season(SeasonWindow window, SeasonClientClock.State clock, long game, int side, int x, int z) {
        if (window == null || window.side() != side || clock == null || !clock.effectsEnabled()
                || clock.catchingUp() || game < clock.gameTimeAtReceipt()
                || game - clock.gameTimeAtReceipt() > 2 * SeasonClockPackets.IDLE_PERIOD) return "";
        var cell = window.nearestCell(x + .5, z + .5);
        if (cell == null) return "";
        if (cell.mode() == SeasonLaws.ASEASONAL) return "Aseasonal";
        if (cell.mode() == SeasonLaws.TROPICAL) return "Tropical";
        double phase = SeasonLaws.localPhase(SeasonClientClock.extrapolate(clock, game), cell.lat());
        return switch ((int) (phase * 4)) {
            case 0 -> "Spring";
            case 1 -> "Summer";
            case 2 -> "Autumn";
            default -> "Winter";
        };
    }

    String temperature(AtmosphereNow now, int side, AtlasSample sample, int x, int z) {
        return observe(now, side, sample, x, z).local();
    }

    Reading observe(AtmosphereNow now, int side, AtlasSample sample, int x, int z) {
        // A coarse atlas tile may stand for many chunks. Never use a remote representative's elevation.
        if (sample == null || sample.chunkX() != (x >> 4) || sample.chunkZ() != (z >> 4)
                || !now.ready() || now.holding() || now.jumpBlend() > 0 || now.staleFactor() < 1
                || now.extrapolateTicks() > AtmosState.STEP_TICKS || !Double.isFinite(now.weatherTick())
                || !valid(now.frameA(), side) || !valid(now.frameB(), side)
                || !CameraRain.covered(now, x + .5, z + .5)) return EMPTY;
        int ground = sample.height();
        if (now == last && x == lastX && z == lastZ && ground == lastY) return lastReading;
        var point = WeatherSampler.sample(now.frameA(), now.frameB(), x + .5, ground + 1., z + .5,
                ground, now.weatherTick(), null);
        String air = Float.isFinite(point.airC) ? "Air " + Math.round(point.airC) + "\u00b0C" : "";
        last = now;
        lastX = x;
        lastY = ground;
        lastZ = z;
        lastReading = new Reading(air, now.introRamp() >= 1 ? phase(point) : "");
        return lastReading;
    }

    // Reuse the sampled column and the game's hazard thresholds. Pellets are already
    // included in the solid rate. Retain the radar's mixed band for ordinary rain/snow.
    static String phase(WeatherSample point) {
        if (!(point.rainIntensity > 0 || point.snowIntensity > 0)) return "";
        var wet = AtmosphereWeatherAdapter.natural(point, 1);
        // A shaft can deliver hail below the ordinary rain event threshold.
        var event = AtmosphereWeatherAdapter.classify(wet, 0, null, 0).event();
        if (event.kind() == WeatherEventState.Kind.HAIL) return "Hail " + Math.round(event.hailDiameterMm()) + " mm";
        if (Math.max(wet.rain(), wet.snow()) <= .01) return "";
        if (event.kind() == WeatherEventState.Kind.FREEZING_RAIN) return "Freezing rain";
        if (wet.snow() > wet.rain() && point.sleet >= .5 * point.snowIntensity) return "Sleet";
        double total = (double) point.rainMmPerTick + point.snowMmPerTick;
        if (!(total > 0)) return "";
        double liquid = point.rainMmPerTick / total;
        return liquid < 96 / 255.0 ? "Snow" : liquid > 160 / 255.0 ? "Rain" : "Rain and snow";
    }

    private static boolean valid(WeatherFrame frame, int side) {
        return frame != null && frame.health() == 0 && frame.globalCellsX() * frame.cellWidth() == side;
    }
}
