package org.realisticworldgen.client;

import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.List;

/**
 * Phase-2 plan P2-6: how the live atmosphere's sky darkness, sun occlusion, visibility and fog layer become the numbers
 * vanilla's own rain level, thunder level and fog end consume. Pure (no Minecraft types), so the tests drive it directly.
 *
 * <p>The targets are functions of the live sample; what is shown is the {@link Smoother}'s value, which moves at most
 * {@link #SLEW} (2%) of its range per tick toward the target, so a rain ring, a deck edge or the top of a fog layer passing
 * the camera never pops: a full change takes at least 50 ticks.
 */
public final class AtmosphereSkyMapping {
    private AtmosphereSkyMapping() {}

    /** The most a displayed value moves in one tick, as a share of its range. */
    public static final double SLEW = .02;
    /** Sky darkness at which vanilla's rain level reaches 1. */
    static final double DARKNESS_FOR_FULL_RAIN = .75;
    /**
     * The floor of the rain level from sun occlusion (a bright overcast still dims the sun, but not like rain). WX-3: 0.6 -> 0.35.
     * Whether the level counts as raining no longer reads this (see {@link #raining}), so the floor only greys the sky, sun and stars.
     */
    static final double OCCLUSION_RAIN_FLOOR = .35;
    /** Thunder level starts at this sky darkness and reaches 1 {@link #THUNDER_SPAN} later. */
    static final double THUNDER_START = .55, THUNDER_SPAN = .35;
    /** Thunder level is multiplied by this when no cell within {@link #FLASH_RADIUS} flashes. */
    static final double NO_FLASH_THUNDER = .6;
    static final double FLASH_RADIUS = 10_000;
    /** The shortest fog end the visibility rule gives, the end inside a deck, and the fog layer's end at density 1 and its span to 0. */
    static final double MIN_END = 24, DECK_END = 20, LAYER_NEAR = 24, LAYER_SPAN = 200;
    /** Where the fog starts, as a share of its end. 0.15 put full fog at 2 blocks of a 16-block deck end and blocked the view around a mountain-top camera. */
    public static final double START_SHARE = .35;

    /** Vanilla rain level for the sky: {@code clamp01(skyDarkness / 0.75)}, raised to {@code 0.6 * sunOcclusion} when larger. */
    public static double rainLevel(double skyDarkness, double sunOcclusion) {
        return Math.max(clamp01(skyDarkness / DARKNESS_FOR_FULL_RAIN), OCCLUSION_RAIN_FLOOR * clamp01(sunOcclusion));
    }

    /**
     * Whether {@code Level.isRaining()} answers true at the camera. Individual blocks use the local column and shelter.
     * The camera shows rain or snow when the shown intensity (after the WX-2 knee) is above 0. A dry overcast
     * therefore dims the sky through {@link #rainLevel} without calling it raining; before WX-3 a rain level of 0.6 from sun occlusion
     * alone crossed vanilla's 0.2 line, which is why the sky reported rain under every deck.
     */
    public static boolean raining(double shownRain) {
        return shownRain > 0;
    }

    /**
     * A dry dust storm's sky: the displayed rain (or thunder) level scaled by {@code 1 - dust} (the eased sandstorm share the fog uses, 0..1).
     * The sampler's sky darkness is cloud optical depth, which a haboob over a rain-making atmosphere keeps; the player must not see rain
     * level 1 inside a dry wall of dust.
     */
    public static double dryLevel(double level, double dust) {
        return level * (1 - clamp01(dust));
    }

    /** Vanilla thunder level: {@code clamp01((skyDarkness - 0.55) / 0.35)}, times 0.6 when no cell within 10 km flashes. */
    public static double thunderLevel(double skyDarkness, boolean flashNearby) {
        return clamp01((skyDarkness - THUNDER_START) / THUNDER_SPAN) * (flashNearby ? 1 : NO_FLASH_THUNDER);
    }

    /** Whether any cell with a positive flash rate is within 10 km of the point (cells are absolute x, z). */
    public static boolean flashNearby(List<CellView> cells, double x, double z) {
        return flashNearby(cells, x, z, null);
    }

    // FlashGenerator folds strikes back onto the planet. As for thunder, use the
    // nearest image to the listener, with the full map span, never the packet width.
    static double nearest(double position, double eye, WeatherFrame frame, boolean xAxis) {
        if (frame == null || frame.topology() != PlanetConfig.Topology.WRAPPED) return position;
        double span = (xAxis ? frame.globalCellsX() : frame.globalCellsZ()) * frame.cellWidth();
        return span > 0 && Double.isFinite(span) ? position - span * Math.rint((position - eye) / span) : position;
    }

    static double flashDistance(double x, double z, double eyeX, double eyeZ, WeatherFrame frame) {
        return Math.hypot(nearest(x, eyeX, frame, true) - eyeX, nearest(z, eyeZ, frame, false) - eyeZ);
    }

    static boolean flashNearby(List<CellView> cells, double x, double z, WeatherFrame frame) {
        for (var c : cells) {
            if (c.flashPerMin > 0 && flashDistance(c.x, c.z, x, z, frame) <= FLASH_RADIUS) return true;
        }
        return false;
    }

    /** Visibility rule: {@code clamp(visibility, 12, renderEnd)}; the render end itself (no fog) when not shorter. */
    public static double visibilityEnd(double visibilityBlocks, double renderEnd) {
        double cap = Math.max(renderEnd, MIN_END);
        if (!(visibilityBlocks >= 0)) return cap;
        return Math.clamp(visibilityBlocks, MIN_END, cap);
    }

    /** Inside a deck ({@code inCloud} 1) the end is 20 blocks. */
    public static double deckEnd(double inCloud, double renderEnd) {
        double w = clamp01(inCloud);
        double cap = Math.max(renderEnd, MIN_END);
        return Math.min(cap, cap + (DECK_END - cap) * w);
    }

    /** Below the fog top the end is {@code 24 + 200 (1 - fogDensity)}; at or above it (or with no fog) the render end. */
    public static double layerEnd(double cameraY, double fogTopY, double fogDensity, double renderEnd) {
        double cap = Math.max(renderEnd, MIN_END);
        if (!(fogDensity > 0) || !(cameraY < fogTopY)) return cap;
        return Math.min(cap, LAYER_NEAR + LAYER_SPAN * (1 - clamp01(fogDensity)));
    }

    private static double smooth(double a, double b, double value) {
        double t = clamp01((value - a) / (b - a));
        return t * t * (3 - 2 * t);
    }

    /** How much the underside obscures the air between the cloud and the observer. */
    public static double underDeckWeight(double gap, double lowCover, double darkness) {
        if (!(gap >= 0 && gap < 260)) return 0;
        return smooth(.5, .9, lowCover) * smooth(.25, .7, darkness) * (1 - smooth(20, 260, gap));
    }

    public static double underDeckEnd(double gap, double weight, double cap) {
        if (!(weight > 0)) return cap; // No mesh has a NaN gap.
        // Join the base band to the wider bank before the height falloff starts.
        double near = 44 + 66 * smooth(16, 20, gap);
        return cap - Math.max(0, cap - near) * clamp01(weight);
    }

    /** Moves {@code current} toward {@code target} by at most {@code SLEW * range}; a NaN target holds. */
    public static double slew(double current, double target, double range) {
        if (!(target == target)) return current;
        double step = SLEW * Math.max(range, 1e-9);
        return target > current ? Math.min(target, current + step) : Math.max(target, current - step);
    }

    /** One tick's inputs: the live sample's scalars at the camera, the camera height and the render distance in blocks. */
    public record Input(boolean ready, double skyDarkness, double sunOcclusion, boolean flashNearby,
                        double visibilityBlocks, double inCloud, double fogDensity, double fogTopY, double cameraY,
                        double renderEnd) {
        /** No frame yet: sky as clear, no fog. */
        public static Input clear(double renderEnd) {
            return new Input(false, 0, 0, false, Double.POSITIVE_INFINITY, 0, 0, Double.NaN, 0, renderEnd);
        }
    }

    /** The displayed sky and fog values, each slewed at 2% of its range per tick. Client thread. */
    public static final class Smoother {
        private double rain, thunder, visEnd, deckEnd, layerEnd, renderEnd = Double.NaN;
        private double underEnd, underWeight;
        private final double[] tint = new double[3];

        public void reset() {
            rain = thunder = underWeight = 0;
            renderEnd = Double.NaN;
        }

        public void step(Input in) {
            step(in, Double.NaN, 0, 0);
        }

        public void step(Input in, double baseY, double lowCover, int underside) {
            double cap = Math.max(in.renderEnd(), MIN_END);
            if (renderEnd != renderEnd) {
                visEnd = deckEnd = layerEnd = underEnd = cap;
            } else if (cap != renderEnd) {
                // Preserve the displayed fraction of each fade before taking the next weather step.
                // A clear horizon follows a distance change immediately, in either direction.
                visEnd = rebase(visEnd, MIN_END, cap);
                deckEnd = rebase(deckEnd, DECK_END, cap);
                layerEnd = rebase(layerEnd, LAYER_NEAR, cap);
                underEnd = rebase(underEnd, MIN_END, cap);
            }
            renderEnd = cap;
            double tRain = 0, tThunder = 0, tVis = cap, tDeck = cap, tLayer = cap;
            if (in.ready()) {
                tRain = rainLevel(in.skyDarkness(), in.sunOcclusion());
                tThunder = thunderLevel(in.skyDarkness(), in.flashNearby());
                tVis = visibilityEnd(in.visibilityBlocks(), cap);
                tDeck = deckEnd(in.inCloud(), cap);
                tLayer = layerEnd(in.cameraY(), in.fogTopY(), in.fogDensity(), cap);
            }
            rain = slew(rain, tRain, 1);
            thunder = slew(thunder, tThunder, 1);
            visEnd = slew(visEnd, tVis, cap - MIN_END);
            deckEnd = slew(deckEnd, tDeck, cap - DECK_END);
            layerEnd = slew(layerEnd, tLayer, cap - LAYER_NEAR);
            double gap = baseY - in.cameraY();
            double weight = in.ready() ? underDeckWeight(gap, lowCover, in.skyDarkness()) : 0;
            underEnd = slew(underEnd, underDeckEnd(gap, weight, cap), cap - MIN_END);
            if (weight > 0) {
                for (int i = 0; i < 3; i++) {
                    double target = (underside >> (16 - 8 * i) & 255) / 255.0;
                    tint[i] = underWeight == 0 ? target : slew(tint[i], target, 1);
                }
            }
            underWeight = slew(underWeight, weight, 1);
        }

        private double rebase(double end, double floor, double cap) {
            if (renderEnd <= floor || end >= renderEnd) return cap;
            double fraction = clamp01((renderEnd - end) / (renderEnd - floor));
            return cap - fraction * (cap - floor);
        }

        public double underWeight() { return underWeight; }

        public float tint(float original, int channel) {
            return (float) (original + (tint[channel] - original) * (.65 * underWeight));
        }

        public float rain() {return (float) rain;}

        public float thunder() {return (float) thunder;}

        /** The thickest active rule wins. */
        public double fogEnd() {
            return renderEnd != renderEnd ? Double.POSITIVE_INFINITY
                    : Math.min(underEnd, Math.min(visEnd, Math.min(deckEnd, layerEnd)));
        }

        /** How far into a cloud deck the camera is, 0 (clear) to 1 (the deck's own end), from the displayed deck end. */
        public double cloudShare() {
            if (renderEnd != renderEnd || !(renderEnd > DECK_END)) return 0;
            return clamp01((renderEnd - deckEnd) / (renderEnd - DECK_END));
        }

        /** The render distance in blocks the fog end is measured against (NaN before the first step). */
        public double renderEnd() {return renderEnd;}
    }

    private static double clamp01(double v) {
        return v != v ? 0 : Math.max(0, Math.min(1, v));
    }
}
