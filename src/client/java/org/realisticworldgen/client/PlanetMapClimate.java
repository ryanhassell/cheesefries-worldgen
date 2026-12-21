package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.client.season.SeasonClientClock;
import org.realisticworldgen.client.season.SeasonClientField;
import org.realisticworldgen.fabric.season.SeasonClockPackets;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.season.SeasonLaws;
import org.realisticworldgen.planet.season.SeasonWindow;

/** Local observations only. The public atlas strips the climate scalars and the map radar has no thermometer. */
final class PlanetMapClimate {
    private AtmosphereNow last;
    private int lastX, lastY, lastZ;
    private String air;

    String hover(ClientLevel level, int side, AtlasSample sample, int x, int z) {
        var window = SeasonClientField.windowFor(level.dimension().identifier());
        String season = season(window, SeasonClientClock.state(), level.getGameTime(), side, x, z);
        String temperature = AtmosphereFacade.active(level) && AtmosphereView.healthFade() >= 1
                ? temperature(AtmosphereView.player(), side, sample, x, z) : "";
        if (temperature.isEmpty()) return season;
        return season.isEmpty() ? temperature : temperature + "  " + season;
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
        // A coarse atlas tile may stand for many chunks. Never use a remote representative's elevation.
        if (sample == null || sample.chunkX() != (x >> 4) || sample.chunkZ() != (z >> 4)
                || !now.ready() || now.holding() || now.jumpBlend() > 0 || now.staleFactor() < 1
                || now.extrapolateTicks() > AtmosState.STEP_TICKS || !Double.isFinite(now.weatherTick())
                 || !valid(now.frameA(), side) || !valid(now.frameB(), side)
                || !CameraRain.covered(now, x + .5, z + .5)) return "";
        int ground = sample.height();
        if (now == last && x == lastX && z == lastZ && ground == lastY) return air;
        var point = WeatherSampler.sample(now.frameA(), now.frameB(), x + .5, ground + 1., z + .5,
                ground, now.weatherTick(), null);
        air = Float.isFinite(point.airC) ? "Air " + Math.round(point.airC) + "\u00b0C" : "";
        last = now;
        lastX = x;
        lastY = ground;
        lastZ = z;
        return air;
    }

    private static boolean valid(WeatherFrame frame, int side) {
        return frame != null && frame.health() == 0 && frame.globalCellsX() * frame.cellWidth() == side;
    }
}
