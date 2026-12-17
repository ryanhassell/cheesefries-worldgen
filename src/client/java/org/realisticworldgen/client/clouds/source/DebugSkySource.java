package org.realisticworldgen.client.clouds.source;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.planet.atmosphere.AtmosMath;

import java.util.List;
import java.util.function.DoubleSupplier;

/**
 * CM-1 (CLOUD-MAP 2.12): the synthetic, deterministic sky of the GATE. It measures the renderer, not the atmosphere. One low
 * group only: a broken stratocumulus deck whose base is {@link #baseY()} (the fixture puts it 200 blocks above the camera) and
 * {@link #THICKNESS} blocks thick, cover {@code 0.5 + 0.3 n} with {@code n} a fixed {@link #NOISE_CELL}-block value noise in the
 * PATTERN frame; where {@code n < } {@link #CUMULUS_BELOW} the low type is cumulus at cover {@link #CUMULUS_COVER} instead.
 * Mid and high are empty, there are no storms and no rain.
 *
 * <p>Three modes. The clock is one value per call of {@code clock} (the fixture and the game give the client tick plus the
 * partial tick, constant inside a frame), so the pattern offset and the drift can never disagree:
 * <ul>
 *   <li>{@link Mode#FROZEN}: pattern frame fixed, drift held at 0, steering 0 (the "weather_speed 0" sky);</li>
 *   <li>{@link Mode#RIGID}: the pattern frame moves at {@link #WIND} blocks per tick (10 m/s) +X, the steering is the same
 *       everywhere and the drift is its integral, so pattern frame = drift frame: the cover is frozen in its own frame;</li>
 *   <li>{@link Mode#EVOLVING}: as RIGID but the pattern also moves {@link #SHEAR_Z} blocks per tick +Z while the drift stays
 *       10 m/s +X: the field moves relative to the grid (the far-tile shear case).</li>
 * </ul>
 * The weather clock ({@link #tick()}) is held in every mode, so cumulus lives never advance. Render thread only. Pure: no
 * Minecraft types.
 */
public final class DebugSkySource implements CloudSource {
    public enum Mode { FROZEN, RIGID, EVOLVING }

    /** The pattern speed of RIGID and EVOLVING, blocks per tick: 10 m/s. */
    public static final double WIND = 0.5;
    /** The extra pattern speed of EVOLVING, blocks per tick: 5 m/s +Z. */
    public static final double SHEAR_Z = 0.25;
    public static final double THICKNESS = 40;
    public static final double NOISE_CELL = 1500;
    public static final double CUMULUS_BELOW = -0.5;
    public static final float CUMULUS_COVER = 0.25f;
    /** The held weather clock, in day ticks. */
    public static final double HELD_TICK = 6000;

    private static final long SEED = 0xDEB6_5C1A_0000_0001L;
    private static final long SALT = 0x6E01_5E00_0000_0001L;
    /** Source ids carry this signature so they never look like the atmosphere source's. */
    public static final long ID_SIGNATURE = 0xDEB6_0000_0000_0000L;

    private final Mode mode;
    private final double baseY, originX, originZ;
    private final DoubleSupplier clock;
    private final double clock0;

    /**
     * @param baseY the deck base, absolute Y
     * @param originX, originZ added to the world position to give the pattern position at clock 0 (the fixture picks them so the
     *                         camera sits on an edge of the cumulus region)
     * @param clock the client time in ticks (continuous); the motion is measured from its value at construction
     */
    public DebugSkySource(Mode mode, double baseY, double originX, double originZ, DoubleSupplier clock) {
        this.mode = mode;
        this.baseY = baseY;
        this.originX = originX;
        this.originZ = originZ;
        this.clock = clock;
        this.clock0 = clock.getAsDouble();
    }

    public Mode mode() {
        return mode;
    }

    public double baseY() {
        return baseY;
    }

    /** Ticks since this sky was set; the one value every motion below is derived from. */
    private double elapsed() {
        double e = clock.getAsDouble() - clock0;
        return e > 0 ? e : 0;
    }

    /** How far the pattern frame has moved in the world, +X. */
    public double offsetX() {
        return mode == Mode.FROZEN ? 0 : WIND * elapsed();
    }

    /** How far the pattern frame has moved in the world, +Z. */
    public double offsetZ() {
        return mode == Mode.EVOLVING ? SHEAR_Z * elapsed() : 0;
    }

    /** The cloud space's drift (world = cloud space + drift), +X: the integral of the steering wind. */
    public double driftX() {
        return mode == Mode.FROZEN ? 0 : WIND * elapsed();
    }

    public double driftZ() {
        return 0;
    }

    /** The value noise of the pattern, in [-1, 1], at a pattern-frame position. */
    public static double noise(double px, double pz) {
        double u = px / NOISE_CELL, v = pz / NOISE_CELL;
        long i = (long) Math.floor(u), j = (long) Math.floor(v);
        double fu = quintic(u - i), fv = quintic(v - j);
        double a = lattice(i, j), b = lattice(i + 1, j), c = lattice(i, j + 1), d = lattice(i + 1, j + 1);
        double top = a + (b - a) * fu, bottom = c + (d - c) * fu;
        return top + (bottom - top) * fv;
    }

    private static double lattice(long i, long j) {
        return 2.0 * AtmosMath.unit(SEED, SALT, i, j) - 1.0;
    }

    private static double quintic(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    /** The pattern value under a world position now. */
    public double patternAt(double worldX, double worldZ) {
        return noise(worldX - offsetX() + originX, worldZ - offsetZ() + originZ);
    }

    /**
     * A pattern-frame position (x, z) where the pattern sits exactly on the edge of the cumulus region
     * ({@code n = CUMULUS_BELOW}) with the gradient across it steep, so the camera there sees both low types. The first sign
     * change found scanning x along rows z = 0, 100, 200 and so on.
     */
    public static double[] cumulusEdge() {
        for (double z = 0; z < 20000; z += 100) {
            double prev = noise(0, z) - CUMULUS_BELOW;
            for (double x = 5; x < 20000; x += 5) {
                double now = noise(x, z) - CUMULUS_BELOW;
                if ((prev < 0) != (now < 0) && Math.abs(now - prev) > 0.004) {
                    double t = prev / (prev - now);
                    return new double[] {x - 5 + 5 * t, z};
                }
                prev = now;
            }
        }
        return new double[] {0, 0};
    }

    @Override
    public long sourceId() {
        long h = ID_SIGNATURE ^ ((long) mode.ordinal() << 40);
        h = h * 0x9E3779B97F4A7C15L + Double.doubleToLongBits(baseY);
        h = h * 0x9E3779B97F4A7C15L + Double.doubleToLongBits(originX);
        h = h * 0x9E3779B97F4A7C15L + Double.doubleToLongBits(originZ);
        return (h & 0x0000_FFFF_FFFF_FFFFL) | ID_SIGNATURE;
    }

    @Override
    public double tick() {
        return HELD_TICK;
    }

    @Override
    public boolean ready() {
        return true;
    }

    @Override
    public void layers(double x, double z, double groundY, LayerStack out) {
        out.clear(groundY);
        double n = patternAt(x, z);
        out.lowBaseY = (float) baseY;
        out.lowTopY = (float) (baseY + THICKNESS);
        if (n < CUMULUS_BELOW) {
            out.lowType = LayerStack.CUMULUS;
            out.lowCover = CUMULUS_COVER;
        } else {
            out.lowType = LayerStack.STRATOCUMULUS;
            out.lowCover = (float) (0.5 + 0.3 * n);
        }
    }

    @Override
    public void cells(double x, double z, double radius, List<CloudCell> out) {
        // no storms
    }

    @Override
    public void steeringWind(double x, double z, int layerGroup, double[] outXZ) {
        outXZ[0] = mode == Mode.FROZEN ? 0 : WIND;
        outXZ[1] = 0;
    }

    @Override
    public float rainIntensity(double x, double z) {
        return 0;
    }

    /** The renderer treats a live source the way it treats the atmosphere: that is the path the GATE measures. */
    @Override
    public boolean live() {
        return true;
    }
}
