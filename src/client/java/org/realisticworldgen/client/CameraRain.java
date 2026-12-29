package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.fabric.LocalWeatherPackets;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosColumn;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

/** Client-thread visibility of liquid at the camera. Raw precipitation and block phase are independent. */
final class CameraRain {
    private static final double ENTER = .15, LEAVE = .10;
    // Timeline corrections decay in floats. After a late storm packet they can
    // stick at 1.4e-44 forever. Ignore numerical tails only for this visual gate.
    private static final float HAZARD_EPSILON = Math.ulp(1f);
    // Use one chunk as the cutoff for a discontinuous move of the local streak and splash volume.
    private static final double JUMP = 16;
    private static final double LONG_MOVE = 64;
    private Object world, viewer;
    private long source, game;
    private double weather, x, y, z;
    private boolean initialized, wet, lightVisible;
    // One surface-climate publication interval of continuous local rain.
    private static final int CONFIRM = LocalWeatherPackets.SEND_TICKS;
    private int lightTicks;

    void clear() {
        world = viewer = null;
        initialized = wet = lightVisible = false;
        lightTicks = 0;
    }

    boolean visible(Object level) {
        return (wet || lightVisible) && level == world;
    }

    /** Called after the timeline and health corrections, never from a render pass or particle. */
    void update(AtmosphereNow now, Object level, Object player, double cx, double cy, double cz, boolean covered) {
        float rain = now.camera().rain();
        float moisture = rain > LEAVE && rain <= ENTER && level instanceof ClientLevel client
                ? LocalWeatherView.regionalMoisture(client) : -1;
        update(now, level, player, cx, cy, cz, covered, moisture);
    }

    void update(AtmosphereNow now, Object level, Object player, double cx, double cy, double cz, boolean covered,
                float moisture) {
        if (!covered || !now.ready() || !(now.staleFactor() > 0) || !Double.isFinite(now.weatherTick())
                || !Double.isFinite(cx) || !Double.isFinite(cy) || !Double.isFinite(cz)
                || !Float.isFinite(now.camera().rain())) {
            clear();
            return;
        }
        // A same-source hold ending can change generation during a blend. Only a real discontinuity resets us.
        boolean continued = initialized && level == world && viewer == player && source == now.sourceId()
                && now.gameTime() >= game && now.weatherTick() >= weather && !jumped(now.frameB(), cx, cy, cz, JUMP);
        if (continued && now.gameTime() == game) return;
        var p = now.camera();
        boolean hazard = p.lightningPotential() > HAZARD_EPSILON || p.hailMm() > HAZARD_EPSILON
                || p.freezingRain() > HAZARD_EPSILON;
        double threshold = hazard ? AtmosphereWeatherAdapter.PHASE_MIN
                : continued && wet ? LEAVE : ENTER;
        wet = p.rain() > threshold;
        // A light shower may spend its entire life between the ordinary start and stop thresholds.
        // Allow confirmed local rain throughout the active moisture band.
        // Keep the separate light latch so traces, dry country and lost coverage still clear it.
        boolean light = !wet && p.rain() > LEAVE && now.feet().rain() > LEAVE
                && moisture > (float) AtmosColumn.BAND_MOISTURE_ON && moisture <= 1
                && !now.holding() && now.jumpBlend() == 0 && now.introRamp() == 1 && now.staleFactor() == 1
                && now.extrapolateTicks() <= AtmosState.STEP_TICKS;
        // A server time update can skip one predicted tick. Count the new observation once,
        // never credit the skipped tick. Duplicates returned above and larger gaps start over.
        boolean adjacent = continued && (now.gameTime() == game + 1 || now.gameTime() == game + 2);
        // Visible flakes still veto light rain. While liquid stays dominant at both sites,
        // keep only a completed confirmation so the last flake leaves no gap in the shower.
        boolean clearLight = light && belowFlakeThreshold(p.snow()) && belowFlakeThreshold(now.feet().snow());
        if (clearLight) {
            lightTicks = adjacent ? Math.min(CONFIRM, lightTicks + 1) : 1;
        } else if (!light || !adjacent || lightTicks != CONFIRM
                || !(p.snow() >= 0 && p.snow() < p.rain())
                || !(now.feet().snow() >= 0 && now.feet().snow() < now.feet().rain())) {
            lightTicks = 0;
        }
        lightVisible = clearLight && lightTicks == CONFIRM;
        world = level;
        viewer = player;
        source = now.sourceId();
        game = now.gameTime();
        weather = now.weatherTick();
        x = cx;
        y = cy;
        z = cz;
        initialized = true;
    }

    // Light rain already requires liquid above LEAVE at both sites. A smaller solid
    // share must not hide it before LocalSnow can spend a flake or sleet slot.
    private static boolean belowFlakeThreshold(float snow) {
        return Float.isFinite(snow) && AtmosphereWeatherAdapter.shown(snow) < AtmosphereWeatherAdapter.FLAKE_MIN;
    }

    // Air runs before the next camera publication. A teleport can still be inside
    // the old window. Use the long-move boundary, independent of streak hysteresis.
    boolean localTo(Air.State s, WeatherFrame frame) {
        return initialized && world == s.level && viewer == s.player
                && Double.isFinite(s.x) && Double.isFinite(s.y) && Double.isFinite(s.z)
                && !jumped(frame, s.x, s.y, s.z, LONG_MOVE);
    }

    private boolean jumped(WeatherFrame frame, double cx, double cy, double cz, double limit) {
        double dx = cx - x, dy = cy - y, dz = cz - z;
        if (frame != null && frame.topology() == PlanetConfig.Topology.WRAPPED) {
            dx = Math.IEEEremainder(dx, frame.globalCellsX() * frame.cellWidth());
            dz = Math.IEEEremainder(dz, frame.globalCellsZ() * frame.cellWidth());
        }
        return dx * dx + dy * dy + dz * dz > limit * limit;
    }

    /** The sampler clamps to packet edges. Only trust frames actually covering this camera. */
    static boolean covered(AtmosphereNow now, double x, double z) {
        if (!now.ready() || !Double.isFinite(now.alpha())) return false;
        return (now.alpha() >= 1 || covers(now.frameA(), now.sourceId(), x, z))
                && (now.alpha() <= 0 || covers(now.frameB(), now.sourceId(), x, z));
    }

    private static boolean covers(WeatherFrame f, long source, double x, double z) {
        if (f == null || f.sourceId() != source || !(f.cellWidth() > 0) || !Double.isFinite(f.cellWidth())) return false;
        double w = f.cellWidth();
        double dx = x - (f.blockX(f.originX()) - .5 * w);
        double dz = z - (f.blockZ(f.originZ()) - .5 * w);
        if (f.topology() == PlanetConfig.Topology.WRAPPED) {
            double sx = f.globalCellsX() * w, sz = f.globalCellsZ() * w;
            dx -= Math.floor(dx / sx) * sx;
            dz -= Math.floor(dz / sz) * sz;
        }
        return dx >= 0 && dz >= 0 && dx < f.cellsX() * w && dz < f.cellsZ() * w;
    }
}
