package org.realisticworldgen.client.clouds.style.c;

/**
 * CR17: the style C reference's own hashing and value noise ({@code SoftCloudField.Hash} and {@code SoftCloudField.Noise3}
 * on branch {@code clouds/style-c}), ported exactly: the same 64-bit splitmix-style mixing, the same lattice hash, the same
 * quintic fade, octave offsets and billow prefilter. The march mirror ({@link SoftMarchReference}) evaluates its cloud
 * noise here, so it reproduces the reference value for value.
 *
 * <p>The GPU has no 64-bit integers in GLSL 330. {@code rwg_cloud_march.fsh} carries each 64-bit value as
 * {@code uvec2(lo, hi)} and multiplies through 16-bit halves. {@link #latticeTop24ViaU32} is that shader code written
 * line for line in Java with 32-bit {@code int}s only; {@code SoftNoise64Tests} checks it against the 64-bit
 * {@link #lattice} for many lattice points, including negative ones. The shader keeps the top 24 bits of the hash where
 * the reference keeps 53 (a float has 24); the difference is below 2^-24 per lattice value.
 *
 * <p>A 64-bit seed reaches the GPU as four 16-bit chunks, each exact in a float ({@link #chunks16}).
 *
 * <p>Pure: {@code java.*} only. Nothing throws.
 */
public final class SoftNoise64 {
    /** The splitmix-style constants of the reference. */
    static final long K1 = 0x9E3779B97F4A7C15L;
    static final long K2 = 0xBF58476D1CE4E5B9L;
    static final long K3 = 0x94D049BB133111EBL;
    /** The lattice constants of the reference (each below 2^32, multiplied with a sign-extended int). */
    static final long LX = 0x8DA6B343L;
    static final long LY = 0xD8163841L;
    static final long LZ = 0xCB1AB31FL;
    /** Per-octave seed steps: fbm and billow. */
    static final long FBM_STEP = 0x1F1F1FL;
    static final long BILLOW_STEP = 0x2F2F2FL;

    private SoftNoise64() {}

    // ------------------------------------------------------------------------------------------------- hashing ---

    /** The reference's {@code Hash.mix}. */
    public static long mix(long a, long b, long c) {
        long h = a * K1 + b;
        h = (h ^ (h >>> 31)) * K2 + c;
        h = (h ^ (h >>> 29)) * K3;
        return h ^ (h >>> 32);
    }

    /** The reference's {@code Hash.unit}: a value in [0, 1) from 53 bits. */
    public static double unit(long seed, long a, long b) {
        long h = mix(mix(seed, a, b), b * 0x632BE59BD9B4E019L, a ^ 0x3C6EF372FE94F82BL);
        return (h >>> 11) * 0x1.0p-53;
    }

    /** The four 16-bit chunks of a 64-bit seed, low first, as the GPU receives them (each exact in a float). */
    public static float[] chunks16(long seed) {
        return new float[]{(float) (seed & 0xFFFF), (float) ((seed >>> 16) & 0xFFFF), (float) ((seed >>> 32) & 0xFFFF),
                (float) ((seed >>> 48) & 0xFFFF)};
    }

    /** The 64-bit seed back from its four 16-bit chunks (non-integral or out-of-range chunks are clamped). */
    public static long fromChunks16(float c0, float c1, float c2, float c3) {
        return chunk(c0) | (chunk(c1) << 16) | (chunk(c2) << 32) | (chunk(c3) << 48);
    }

    private static long chunk(float c) {
        if (!(c >= 0)) {
            return 0;
        }
        return Math.min(0xFFFF, (long) c);
    }

    // --------------------------------------------------------------------------------------------- value noise ---

    /** The reference's {@code Noise3.lattice}: a value in [0, 1) at an integer lattice point. */
    public static double lattice(long seed, int x, int y, int z) {
        long h = seed ^ (x * LX) ^ (y * LY) ^ (z * LZ);
        h *= K1;
        h ^= h >>> 29;
        h *= K2;
        h ^= h >>> 32;
        return (h >>> 11) * 0x1.0p-53;
    }

    /**
     * The shader's {@code lattice} written with 32-bit ints only, as {@code rwg_cloud_march.fsh} does it with
     * {@code uvec2(lo, hi)}: returns the top 24 bits of the 64-bit hash (an int in [0, 2^24)).
     */
    static int latticeTop24ViaU32(int seedLo, int seedHi, int x, int y, int z) {
        int[] h = {seedLo, seedHi};
        int[] p = mulSigned(x, (int) LX);
        h[0] ^= p[0];
        h[1] ^= p[1];
        p = mulSigned(y, (int) LY);
        h[0] ^= p[0];
        h[1] ^= p[1];
        p = mulSigned(z, (int) LZ);
        h[0] ^= p[0];
        h[1] ^= p[1];
        h = mul64(h, (int) K1, (int) (K1 >>> 32));
        int[] s = shr64(h, 29);
        h[0] ^= s[0];
        h[1] ^= s[1];
        h = mul64(h, (int) K2, (int) (K2 >>> 32));
        h[0] ^= h[1];
        return h[1] >>> 8;
    }

    /** The shader's {@code mul32x32}: the full 64-bit product of two unsigned 32-bit values, through 16-bit halves. */
    static int[] mul32x32(int a, int b) {
        int a0 = a & 0xFFFF;
        int a1 = a >>> 16;
        int b0 = b & 0xFFFF;
        int b1 = b >>> 16;
        int p00 = a0 * b0;
        int p01 = a0 * b1;
        int p10 = a1 * b0;
        int p11 = a1 * b1;
        int mid = (p00 >>> 16) + (p01 & 0xFFFF) + (p10 & 0xFFFF);
        int lo = (mid << 16) | (p00 & 0xFFFF);
        int hi = p11 + (p01 >>> 16) + (p10 >>> 16) + (mid >>> 16);
        return new int[]{lo, hi};
    }

    /** The shader's {@code mul_signed}: a sign-extended int times an unsigned 32-bit constant, as 64 bits. */
    static int[] mulSigned(int x, int c) {
        int[] p = mul32x32(x, c);
        if (x < 0) {
            p[1] -= c;
        }
        return p;
    }

    /** The shader's {@code mul64}: 64 by 64 bits, the low 64 bits of the product. */
    static int[] mul64(int[] a, int bLo, int bHi) {
        int[] p = mul32x32(a[0], bLo);
        p[1] += a[0] * bHi + a[1] * bLo;
        return p;
    }

    /** The shader's {@code shr64} for a shift of 1 to 31 bits. */
    static int[] shr64(int[] a, int n) {
        return new int[]{(a[0] >>> n) | (a[1] << (32 - n)), a[1] >>> n};
    }

    /** The reference's quintic fade. */
    static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    /** The reference's {@code Noise3.value}: trilinear value noise with the quintic fade, in [0, 1). */
    public static double value(long seed, double x, double y, double z) {
        int ix = (int) Math.floor(x);
        int iy = (int) Math.floor(y);
        int iz = (int) Math.floor(z);
        double fx = fade(x - ix);
        double fy = fade(y - iy);
        double fz = fade(z - iz);
        double c000 = lattice(seed, ix, iy, iz);
        double c100 = lattice(seed, ix + 1, iy, iz);
        double c010 = lattice(seed, ix, iy + 1, iz);
        double c110 = lattice(seed, ix + 1, iy + 1, iz);
        double c001 = lattice(seed, ix, iy, iz + 1);
        double c101 = lattice(seed, ix + 1, iy, iz + 1);
        double c011 = lattice(seed, ix, iy + 1, iz + 1);
        double c111 = lattice(seed, ix + 1, iy + 1, iz + 1);
        double x00 = c000 + (c100 - c000) * fx;
        double x10 = c010 + (c110 - c010) * fx;
        double x01 = c001 + (c101 - c001) * fx;
        double x11 = c011 + (c111 - c011) * fx;
        double y0 = x00 + (x10 - x00) * fy;
        double y1 = x01 + (x11 - x01) * fy;
        return y0 + (y1 - y0) * fz;
    }

    /** The reference's {@code Noise3.fbm3}. */
    public static double fbm3(long seed, double x, double y, double z, int octaves) {
        double sum = 0;
        double amp = 0.5;
        double norm = 0;
        for (int o = 0; o < octaves; o++) {
            sum += amp * value(seed + o * FBM_STEP, x, y, z);
            norm += amp;
            x = x * 2.03 + 17.1;
            y = y * 2.03 + 3.7;
            z = z * 2.03 + 9.3;
            amp *= 0.5;
        }
        return sum / norm;
    }

    /** The reference's {@code Noise3.fbm2}: {@link #fbm3} at y 0.5. */
    public static double fbm2(long seed, double x, double z, int octaves) {
        return fbm3(seed, x, 0.5, z, octaves);
    }

    /**
     * The reference's {@code Noise3.billow} in [0, 1]: rounded bubbles with creases; octaves shorter than {@code minWave}
     * (noise units) fade to the constant 0.62, the prefilter for big voxels.
     */
    public static double billow(long seed, double x, double y, double z, int octaves, double minWave) {
        double sum = 0;
        double amp = 0.5;
        double norm = 0;
        double wave = 1;
        for (int o = 0; o < octaves; o++) {
            double k = Math.min(1, Math.max(0, (wave - minWave) / Math.max(1e-9, minWave)));
            double n = 1 - Math.abs(2 * value(seed + o * BILLOW_STEP, x, y, z) - 1);
            sum += amp * k * n + amp * (1 - k) * 0.62;
            norm += amp;
            x = x * 2.07 + 11.3;
            y = y * 2.07 + 5.1;
            z = z * 2.07 + 7.7;
            amp *= 0.5;
            wave *= 0.483;
        }
        return sum / norm;
    }
}
