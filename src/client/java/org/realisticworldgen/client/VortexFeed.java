package org.realisticworldgen.client;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.VortexView;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The client's list of tornado-like vortices within 15 km of the camera (SV-8a; this absorbs the client part of SV-5). One
 * vortex query per client tick, nearest first; the renderer interpolates between this tick's position and the
 * last one with the frame's partial tick, so a funnel moves smoothly at any frame rate without a second sampler call.
 *
 * <p>The sampler already does the interpolation of the two frames, the presence ramp of a newcomer and the dead reckoning of
 * a late pair ({@link WeatherSampler#vortices}); this class copies what the renderer needs (the sampler's views are reused
 * objects) and integrates the visual spin per vortex so a change of wind never makes the bands jump.
 *
 * <p>Pure apart from the sampler: no Minecraft types, so it is tested in plain JUnit.
 */
public final class VortexFeed {
    /** How far the feed looks: the funnel is visible to 15 km by day. */
    public static final double RADIUS = FunnelGeometry.VISIBLE;
    /** Seconds per client tick. */
    private static final double DT = 0.05;

    /** The sampler (a seam for tests). */
    @FunctionalInterface
    public interface Source {
        void vortices(WeatherFrame a, WeatherFrame b, double x, double z, double radius, double tick, List<VortexView> out);
    }

    // Soft packs the lowering into its own volume. Off has no deck to join.
    static double collarEnd(CloudStyle style, double range) {
        return style == CloudStyle.VANILLA_EVOLVED || style == CloudStyle.PUFFY_VOXEL ? range : 0;
    }

    /** One tornado, waterspout or band tornado, copied from its view. */
    public static final class Item {
        public long id;
        public int kind, stage, sense;
        /** The axis now and at the previous tick (the wobbled centre), blocks. */
        public double ax, az, prevAx, prevAz;
        public double vx, vz, vmax, rc, reach, baseY;
        // Relative cloud offset only. Never move the track, ground samples, sound or contact.
        private boolean checkedBirth;
        private double rootX, rootZ, prevReach;

        /** Presence times funnel alpha (0 to 1). */
        public double alpha;
        /** The integrated visual spin now and at the previous tick, radians. */
        public double spin, prevSpin;
        /** Horizontal distance to the camera at the tick, blocks. */
        public double distance;
        /** Filled by the renderer once a tick: ground height under the axis (NaN until known), map colour, the 8 ground heights, the rain rate. */
        public double groundY = Double.NaN, rain;
        /** Where the drawn foot stands: groundY, or lower on a far funnel whose axis chunk is not drawn (projected onto the terrain edge). */
        public double footY = Double.NaN;
        /** The lowest cloud-map deck base over the axis (NaN: no deck), smoothed; and where groundY came from: 0 loaded axis chunk, 1 nearest loaded chunk toward the camera, 2 the camera, 3 a guess. */
        public double deckBaseY = Double.NaN;
        public int groundSrc;
        private double previousRise, rise = Double.NaN;

        // The sampled sheet can come and go as its cover crosses the deck threshold.
        // Track only a nearby shelf, never chase a high detached layer. Per axis, per tick.
        void followCollar() {
            // With no loaded axis, fillShape replaces a buried base by ground + 120.
            // A rise measured from the old physical base would count the climb twice.
            if (groundSrc != 0 && baseY <= groundY) {
                previousRise = rise = 0;
                return;
            }
            double gap = deckBaseY - baseY;
            double target = kind == FunnelGeometry.KIND_TORNADO && gap > 0 && gap < 96
                    ? Math.min(64, gap) * (1 - Math.max(0, gap - 64) / 32) : 0;
            previousRise = Double.isNaN(rise) ? target : rise;
            rise = previousRise + Math.clamp(target - previousRise, -3, 3);
        }

        double collar(float partial, double distance, double end) {
            if (!(end > distance && rise >= 0) || kind != FunnelGeometry.KIND_TORNADO) return 0;
            return (previousRise + (rise - previousRise) * partial)
                    * CloudDistanceFade.opacity(distance, end);
        }

        public int groundRgb = 0x976D4D;
        public final double[] ground8 = new double[8];
        public boolean seen;
        /** The authoritative contact flag. A nearly complete reach can round to 1 on the wire. */
        public boolean touchdown;
        /** Tallest canopy above the ground round the axis, blocks (filled by the renderer). */
        public double canopy;
        /** Sky darkness (0 to 1) sampled at the axis: how thick the storm deck over the funnel is. */
        public double skyDark;

        // Interpolate on the axis clock. Let the lowering follow the spreading
        // flank, easing back onto the track before the last quarter of descent.
        void applyRoot(FunnelGeometry.Params p, float partial) {
            double r = prevReach + (reach - prevReach) * partial;
            double hold = !touchdown && stage == FunnelGeometry.FORMING ? Math.max(0, 1 - r / .75) : 0;
            p.rootX = rootX * hold * hold;
            p.rootZ = rootZ * hold * hold;
        }

        private void matchRoot(List<CellView> cells, double sx, double sz) {
            // The wire has no parent id. Only trust a single nearby shallow supercell
            // with matching base and motion. Leave developed towers alone.
            CellView parent = null;
            for (CellView c : cells) {
                if (c.kind != CloudCell.KIND_SUPERCELL || c.topY <= c.baseY || c.topY - c.baseY > 64
                        || Math.abs(c.baseY - baseY) > 2 || Math.abs(c.vx - vx) > .5 || Math.abs(c.vz - vz) > .5
                        || Math.hypot(image(c.x, ax, sx) - ax, image(c.z, az, sz) - az) > Math.min(320, .55 * c.r)) continue;
                if (parent != null) return;
                parent = c;
            }
            if (parent != null) {
                rootX = .8 * (image(parent.x, ax, sx) - ax);
                rootZ = .8 * (image(parent.z, az, sz) - az);
            }
        }

        /** The wind factor of the stage envelope as far as the view tells: 1 until the rope, then the wind falling to 0. */
        public double windFactor() {
            return stage == FunnelGeometry.ROPE_STAGE ? Math.max(0, Math.min(1, (vmax - 15) / 30.0)) : 1.0;
        }
    }

    private final Map<Long, Item> byId = new HashMap<>();
    private final List<Item> items = new ArrayList<>();
    private final List<VortexView> scratch = new ArrayList<>();
    private final List<CellView> birthCells = new ArrayList<>();
    // Vortex sampling filters by wrapped distance but returns the planet's canonical
    // coordinates. Draw the same image as the cloud source and interpolate locally.
    private final double[] periods = new double[2];

    private static double image(double value, double reference, double side) {
        return side > 0 ? value - side * Math.rint((value - reference) / side) : value;
    }

    private long lastTick = Long.MIN_VALUE;
    private int evaluations;

    /** The tornadoes nearest first (read-only for the renderer, which fills the ground fields). */
    public List<Item> items() {
        return items;
    }

    /** How many vortex queries (one per tick at most). */
    public int evaluations() {
        return evaluations;
    }

    public void clear() {
        byId.clear();
        items.clear();
        lastTick = Long.MIN_VALUE;
    }

    /**
     * Once per client tick. {@code weatherTick} is the sampler's tick for this game tick; {@code (camX, camZ)} the camera.
     * A second call in the same game tick, or with no pair, changes nothing.
     */
    public void update(long gameTick, WeatherFrame a, WeatherFrame b, double camX, double camZ, double weatherTick, Source source) {
        if (gameTick == lastTick) return;
        lastTick = gameTick;
        if (a == null && b == null) {
            byId.clear();
            items.clear();
            return;
        }
        evaluations++;
        boolean wrapped = WeatherSampler.wrapSides(b != null ? b : a, periods);
        double sx = wrapped ? periods[0] : 0, sz = wrapped ? periods[1] : 0;
        source.vortices(a, b, camX, camZ, RADIUS, weatherTick, scratch);
        for (Item it : byId.values()) it.seen = false;
        items.clear();
        for (VortexView v : scratch) {
            if (v.isCyclone()) continue;
            double ax = image(v.cx, camX, sx), az = image(v.cz, camZ, sz);
            Item it = byId.get(v.id);
            boolean fresh = it == null;
            if (fresh) {
                it = new Item();
                it.id = v.id;
                it.prevAx = ax;
                it.prevAz = az;
                java.util.Arrays.fill(it.ground8, Double.NaN);
                byId.put(v.id, it);
            } else {
                it.prevAx = image(it.ax, ax, sx);
                it.prevAz = image(it.az, az, sz);
            }
            it.seen = true;
            it.kind = v.kind;
            it.stage = v.stage;
            it.sense = v.sense >= 0 ? 1 : -1;
            it.ax = ax;
            it.az = az;
            it.vx = v.vx;
            it.vz = v.vz;
            it.vmax = v.vmax;
            it.rc = v.radius;
            it.prevReach = fresh ? v.funnelReach : it.reach;
            it.reach = v.funnelReach;
            it.touchdown = v.touchdown;
            it.baseY = v.baseY;
            it.alpha = Math.max(0, Math.min(1, v.presence * v.funnelAlpha));
            it.prevSpin = fresh ? 0 : it.spin;
            it.spin = (fresh ? 0 : it.spin) + FunnelGeometry.omegaVis(v.vmax * v.presence, v.radius) * DT;
            if (fresh) it.prevSpin = it.spin;
            it.distance = Math.hypot(ax - camX, az - camZ);
            items.add(it);
        }
        // Finish copying sampler views before the one-time cell lookup. Repeated
        // matching could jump between towers on a packet change or as the parent grows.
        for (Item it : items) {
            if (!it.checkedBirth && it.reach > 0) {
                it.checkedBirth = true;
                if (it.kind == FunnelGeometry.KIND_TORNADO && it.stage == FunnelGeometry.FORMING
                        && !it.touchdown && it.reach < .125) {
                    WeatherSampler.cells(a, b, it.ax, it.az, 320, weatherTick, birthCells);
                    it.matchRoot(birthCells, sx, sz);
                    birthCells.clear();
                }
            }
        }
        byId.values().removeIf(it -> !it.seen);
        items.sort((p, q) -> Double.compare(p.distance, q.distance));
    }
}
