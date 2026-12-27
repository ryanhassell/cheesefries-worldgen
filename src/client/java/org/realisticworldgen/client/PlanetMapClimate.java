package org.realisticworldgen.client;

import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.client.season.SeasonClientClock;
import org.realisticworldgen.client.season.SeasonClientField;
import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.fabric.season.SeasonClockPackets;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.season.SeasonLaws;
import org.realisticworldgen.planet.season.SeasonWindow;

/** Local observations only. The public atlas strips the climate scalars and the map radar has no thermometer. */
final class PlanetMapClimate {
    private AtmosphereNow last;
    private int lastX, lastY, lastZ;
    private static final String[] TOWARD = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    record Wind(String speed, String direction, String gust) {
        static final Wind NONE = new Wind("", "", "");
        static final Wind CALM = new Wind("Wind calm", "", "");

        // Fit complete readings in one line. Never clip a unit or a compass point.
        String fit(int room, ToIntFunction<String> width) {
            if (!gust.isEmpty() && width.applyAsInt(gust) <= room) return gust;
            if (!direction.isEmpty() && width.applyAsInt(direction) <= room) return direction;
            return !speed.isEmpty() && width.applyAsInt(speed) <= room ? speed : "";
        }
    }

    record Reading(String local, String phase, Wind wind) {}
    private static final Reading EMPTY = new Reading("", "", Wind.NONE);
    private Reading lastReading;

    @FunctionalInterface interface Sampler {
        WeatherSample sample(AtmosphereNow now, double x, double y, double z, double ground);
    }
    private final Sampler sampler;
    private final Supplier<AtmosphereTimeline.Pair> livePair;

    PlanetMapClimate(Sampler sampler) { this(sampler, null); }

    PlanetMapClimate(Sampler sampler, Supplier<AtmosphereTimeline.Pair> livePair) {
        this.sampler = sampler;
        this.livePair = livePair;
    }

    // A detached snapshot has no player surface correction.
    PlanetMapClimate() {
        this((now, x, y, z, ground) -> WeatherSampler.sample(now.frameA(), now.frameB(),
                x, y, z, ground, now.weatherTick(), null));
    }

    static PlanetMapClimate live() {
        return new PlanetMapClimate((now, x, y, z, ground) ->
                AtmosphereView.sampleAt(x, y, z, ground, 0, null), AtmosphereView::pair);
    }

    Reading hover(ClientLevel level, int side, AtlasSample sample, int x, int z) {
        var window = SeasonClientField.windowFor(level.dimension().identifier());
        String season = season(window, SeasonClientClock.state(), level.getGameTime(), side, x, z);
        Reading reading = AtmosphereFacade.active(level) && AtmosphereView.healthFade() >= 1
                ? observe(AtmosphereView.player(), side, sample, x, z) : EMPTY;
        if (season.isEmpty()) return reading;
        String text = reading.local().isEmpty() ? season : reading.local() + "  " + season;
        return new Reading(text, reading.phase(), reading.wind());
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
        // A window can change after the last client tick. A stationary pointer
        // must reject the old pair just as a newly sampled location would.
        if (livePair != null) {
            var held = livePair.get();
            if (held.a() != now.frameA() || held.b() != now.frameB()) return EMPTY;
        }
        int ground = sample.height();
        if (now == last && x == lastX && z == lastZ && ground == lastY) return lastReading;
        // The client timeline includes the local surface factor near the player and
        // fades it to neutral farther away. All three readings share this one query.
        var point = sampler.sample(now, x + .5, ground + 1., z + .5, ground);
        if (point == null) return EMPTY;
        String air = Float.isFinite(point.airC) ? "Air " + Math.round(point.airC) + "\u00b0C" : "";
        last = now;
        lastX = x;
        lastY = ground;
        lastZ = z;
        lastReading = now.introRamp() >= 1 ? new Reading(air, localFall(point),
                windCovered(now, x + .5, z + .5) ? wind(point) : Wind.NONE)
                : new Reading(air, "", Wind.NONE);
        return lastReading;
    }

    // The regional grid can miss a local eyewall. Keep specific hazards ahead of rain.
    private static String localFall(WeatherSample point) {
        String kind = phase(point);
        return point.rainMmPerTick >= AtmosphereMapPackets.HEAVY_RAIN_RATE && "Rain".equals(kind)
                ? "Heavy rain" : kind;
    }

    // Being inside the packet is insufficient. WeatherSampler repeats the last
    // available cell for missing spline taps, which can even reverse the bearing.
    private static boolean windCovered(AtmosphereNow now, double x, double z) {
        WeatherFrame a = now.frameA(), b = now.frameB();
        if (a == b) return supports(a, x, z, 0);
        double alpha = now.alpha(), extra = now.extrapolateTicks();

        // Departure points use the pair's mean grid wind, prior to terrain and
        // storm effects. Bound each axis by the signed wire byte rather than
        // resampling. Reserve a full step so a fixed cursor does not blink as
        // the interpolation fraction cycles. Extrapolation uses both winds.
        double perTick = 128 * FrameQuantizer.WIND_STEP * b.motionScale() / WeatherSampler.TICKS_PER_SECOND;
        double span = b.tick() > a.tick() ? b.tick() - a.tick() : AtmosState.STEP_TICKS;
        double travel = Math.max(span, extra) * perTick;
        return (alpha >= 1 && extra == 0 || a.sourceId() == now.sourceId() && supports(a, x, z, travel))
                && (alpha <= 0 || b.sourceId() == now.sourceId() && supports(b, x, z, travel));
    }

    private static boolean supports(WeatherFrame f, double x, double z, double travel) {
        // Four cubic taps span two cell centres to either side. Leave 1.5
        // cells from the outer edge, except at a true clamped world border.
        double w = f.cellWidth(), margin = 1.5 + travel / w;
        boolean wrap = f.topology() == Topology.WRAPPED;
        return axis((x - f.blockX(f.originX())) / w + .5, f.originX(), f.cellsX(), f.globalCellsX(), wrap, margin)
                && axis((z - f.blockZ(f.originZ())) / w + .5, f.originZ(), f.cellsZ(), f.globalCellsZ(), wrap, margin);
    }

    private static boolean axis(double local, int start, int size, int total, boolean wrap, double margin) {
        if (wrap) {
            if (size >= total) return true;
            local -= total * Math.floor(local / total);
            return local >= margin && local <= size - margin;
        }
        return (start <= 0 || local >= margin) && (start + size >= total || local <= size - margin);
    }

    // Match /planet atmosphere: +X east, +Z south, direction of travel. The
    // sample's gust is an increment in m/s, separate from the steady vector.
    static Wind wind(WeatherSample point) {
        double speed = Math.hypot(point.windX, point.windZ);
        if (!Double.isFinite(speed)) return Wind.NONE;
        if (speed < .3) return Wind.CALM;
        int sector = Math.floorMod(Math.round(Math.atan2(point.windX, -point.windZ) * 4 / Math.PI), 8);
        String magnitude = speed < 1 ? Double.toString(Math.round(speed * 10) / 10.) : Long.toString(Math.round(speed));
        String shortLine = "Wind " + magnitude + " m/s";
        String bearing = TOWARD[sector];
        String full = Float.isFinite(point.gust) && point.gust >= 1
                ? "Wind to " + bearing + " " + magnitude + ", gust +" + Math.round(point.gust) + " m/s" : "";
        return new Wind(shortLine, shortLine + " to " + bearing, full);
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
        boolean pellets = wet.snow() > 0 && point.sleet >= .5 * point.snowIntensity;
        double total = (double) point.rainMmPerTick + point.snowMmPerTick;
        double liquid = total > 0 ? point.rainMmPerTick / total : 0;
        // In the radar's mixed band, name the dominant solid even before it overtakes rain.
        if (pellets && liquid >= 96 / 255.0 && liquid <= 160 / 255.0) return "Rain + sleet";
        if (pellets && wet.snow() > wet.rain()) return "Sleet";
        if (!(total > 0)) return "";
        return liquid < 96 / 255.0 ? "Snow" : liquid > 160 / 255.0 ? "Rain" : "Rain and snow";
    }

    private static boolean valid(WeatherFrame frame, int side) {
        return frame != null && frame.health() == 0 && frame.globalCellsX() * frame.cellWidth() == side;
    }
}
