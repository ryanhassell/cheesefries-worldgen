package org.realisticworldgen.client.clouds.style.c;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The 3D tiling noise of style C (CLOUD-RENDERER.md 2.4, 5.1) as a 2D atlas, because 26.3 has no array or 3D textures
 * ("Array or 3D textures are not yet supported", 2.0). The atlas is a 1,024 × 512 R8 texture of 524,288 bytes (0.5 MB):
 * 32 slices of 128 × 128 texels laid out 8 across and 4 down. Slice {@code s} sits in tile {@code (s % 8, s / 8)}, and
 * texel {@code (x, z)} of that slice is atlas pixel {@code (tileX · 128 + x, tileY · 128 + z)}.
 *
 * <p>{@link #noise3} is the Java mirror of the shader's {@code noise3} in {@code rwg_cloud_march.fsh}: the period is 128
 * in x and z, and the y period of 128 is cut into the 32 slices, so {@code q = fract(p / 128) · (128, 32, 128)} and
 * {@code slice = floor(q.y)}. The mirror reads the nearest texel. The GPU's linear filter is the business of the shader
 * port (CR17), which must agree with this mirror.
 *
 * <p><b>Values.</b> A seeded, periodic, trilinear value noise with two octaves. The first octave has 16 × 8 × 16 lattice
 * cells per period and the second 32 × 16 × 32, so the lattice tiles exactly with the 128-block period. The octaves are
 * weighted 0.65 and 0.35. The design calls it "a seeded 128³ tiling value noise"; the atlas budget (1,024 × 512 texels)
 * holds 32 slices, so the y axis carries 32 samples over the 128-block period, as the spike shader already reads it.
 *
 * <p>Pure: no Minecraft imports. Non-finite inputs to {@link #noise3} return 0 and are counted, never thrown.
 */
public final class SoftNoiseAtlas {
    /** Side of one slice in texels, in x and z. */
    public static final int TILE = 128;
    /** Number of slices; the y axis of the noise, sampled once per 4 blocks of its 128-block period. */
    public static final int SLICES = 32;
    /** Slices across and down the atlas. */
    public static final int COLUMNS = 8;
    public static final int ROWS = 4;
    /** Atlas size in texels and bytes (R8). */
    public static final int WIDTH = COLUMNS * TILE;
    public static final int HEIGHT = ROWS * TILE;
    public static final int BYTES = WIDTH * HEIGHT;

    /** Noise period in blocks in x and z (and in y, mapped onto the slices). */
    public static final double PERIOD = 128.0;

    /** Lattice cells per period for each octave, in x and z, and in y. */
    private static final int[] CELLS_XZ = {16, 32};
    private static final int[] CELLS_Y = {8, 16};
    /** Octave weights; they sum to 1. */
    private static final double[] WEIGHTS = {0.65, 0.35};

    private static final long MIX_A = 0xBF58476D1CE4E5B9L;
    private static final long MIX_B = 0x94D049BB133111EBL;
    private static final AtomicLong CLAMPED = new AtomicLong();

    private SoftNoiseAtlas() {}

    /**
     * The byte index of texel {@code (x, z)} of slice {@code slice}. The arguments are taken modulo the atlas layout, so a
     * caller can never index outside the array: a slice outside [0, 32) or a texel outside [0, 128) is wrapped and
     * counted.
     */
    public static int index(int slice, int x, int z) {
        int s = wrap(slice, SLICES);
        int tx = wrap(x, TILE);
        int tz = wrap(z, TILE);
        if (s != slice || tx != x || tz != z) {
            CLAMPED.incrementAndGet();
        }
        int u = (s % COLUMNS) * TILE + tx;
        int v = (s / COLUMNS) * TILE + tz;
        return v * WIDTH + u;
    }

    /** The slice of an atlas byte index. The inverse of {@link #index}, with {@link #texelX} and {@link #texelZ}. */
    public static int sliceOf(int index) {
        int u = index % WIDTH;
        int v = index / WIDTH;
        return (v / TILE) * COLUMNS + u / TILE;
    }

    /** The x texel of an atlas byte index. */
    public static int texelX(int index) {
        return (index % WIDTH) % TILE;
    }

    /** The z texel of an atlas byte index. */
    public static int texelZ(int index) {
        return (index / WIDTH) % TILE;
    }

    /**
     * Builds the atlas for one seed. Equal seeds give equal bytes. The cost is about 0.5 M texels with two octaves, a
     * few tens of milliseconds, and it runs once per seed (on the worker, or at load).
     */
    public static byte[] generate(long seed) {
        byte[] out = new byte[BYTES];
        for (int s = 0; s < SLICES; s++) {
            for (int z = 0; z < TILE; z++) {
                for (int x = 0; x < TILE; x++) {
                    double v = 0;
                    for (int o = 0; o < WEIGHTS.length; o++) {
                        v += WEIGHTS[o] * octave(seed, o, x, s, z);
                    }
                    int b = (int) Math.round(v * 255.0);
                    out[index(s, x, z)] = (byte) Math.max(0, Math.min(255, b));
                }
            }
        }
        return out;
    }

    /**
     * The shader's {@code noise3(p)} read from the atlas, as a value in [0, 1]. Nearest texel. A non-finite coordinate
     * returns 0 and is counted.
     */
    public static double noise3(byte[] atlas, double px, double py, double pz) {
        if (atlas == null || atlas.length < BYTES) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        if (!(Double.isFinite(px) && Double.isFinite(py) && Double.isFinite(pz))) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        double qx = fract(px / PERIOD) * TILE;
        double qy = fract(py / PERIOD) * SLICES;
        double qz = fract(pz / PERIOD) * TILE;
        int slice = clamp((int) Math.floor(qy), 0, SLICES - 1);
        int tx = clamp((int) Math.floor(qx), 0, TILE - 1);
        int tz = clamp((int) Math.floor(qz), 0, TILE - 1);
        return (atlas[index(slice, tx, tz)] & 0xFF) / 255.0;
    }

    /** Number of inputs that were clamped or replaced since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    /** One octave's trilinear value noise at texel {@code (x, y, z)}, in [0, 1). */
    private static double octave(long seed, int o, int x, int y, int z) {
        double fx = x * CELLS_XZ[o] / (double) TILE;
        double fy = y * CELLS_Y[o] / (double) SLICES;
        double fz = z * CELLS_XZ[o] / (double) TILE;
        int ix = (int) Math.floor(fx);
        int iy = (int) Math.floor(fy);
        int iz = (int) Math.floor(fz);
        double tx = smooth(fx - ix);
        double ty = smooth(fy - iy);
        double tz = smooth(fz - iz);
        double c000 = lattice(seed, o, ix, iy, iz);
        double c100 = lattice(seed, o, ix + 1, iy, iz);
        double c010 = lattice(seed, o, ix, iy + 1, iz);
        double c110 = lattice(seed, o, ix + 1, iy + 1, iz);
        double c001 = lattice(seed, o, ix, iy, iz + 1);
        double c101 = lattice(seed, o, ix + 1, iy, iz + 1);
        double c011 = lattice(seed, o, ix, iy + 1, iz + 1);
        double c111 = lattice(seed, o, ix + 1, iy + 1, iz + 1);
        double x00 = lerp(c000, c100, tx);
        double x10 = lerp(c010, c110, tx);
        double x01 = lerp(c001, c101, tx);
        double x11 = lerp(c011, c111, tx);
        return lerp(lerp(x00, x10, ty), lerp(x01, x11, ty), tz);
    }

    /** A lattice value in [0, 1), periodic: the cell indices wrap at the octave's cell count. */
    private static double lattice(long seed, int o, int ix, int iy, int iz) {
        int mx = Math.floorMod(ix, CELLS_XZ[o]);
        int my = Math.floorMod(iy, CELLS_Y[o]);
        int mz = Math.floorMod(iz, CELLS_XZ[o]);
        long h = mix(seed ^ (0x9E3779B97F4A7C15L * (o + 1)));
        h = mix(h ^ (mx * 0x632BE59BD9B4E019L + my * 0x85157AF5L + mz * 0xC2B2AE3D27D4EB4FL));
        return (h >>> 11) * 0x1.0p-53;
    }

    /** SplitMix64 finaliser. */
    private static long mix(long z) {
        long x = z;
        x = (x ^ (x >>> 30)) * MIX_A;
        x = (x ^ (x >>> 27)) * MIX_B;
        return x ^ (x >>> 31);
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double fract(double a) {
        return a - Math.floor(a);
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : Math.min(v, hi);
    }

    private static int wrap(int v, int period) {
        return Math.floorMod(v, period);
    }
}
