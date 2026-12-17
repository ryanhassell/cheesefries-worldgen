package org.realisticworldgen.client.clouds;

import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The underside of a cloud deck (CLOUD-RENDERER.md 1.3, task CR3): the slab's flat base, and below it a field of hanging
 * lumps that is the same wherever a tile is cut. Pure: no Minecraft types.
 *
 * <p>The lump depth is a sum of three value-noise octaves at wavelengths 420, 170 and 61 blocks, with weights 0.5, 0.3 and
 * 0.2. Its value is in [0, {@link #MAX_DEPTH}] = [0, 16], so the lumps hang at most 16 blocks under the base. Its mean is
 * about 8 blocks. The noise is a hash of its X and Z arguments only, so two tiles that meet agree on every point. The
 * caller passes <em>cloud-space</em> coordinates (the cloud field's own frame, which drifts with the deck, CLOUD-RENDERER
 * 1.3 and 1.4), not world X and Z. Its slope is at most 1.5 per wavelength, so the lumps change by at most about 0.15
 * blocks in one block of travel.
 *
 * <p>A lump can hang 16 blocks under a base that is only a few blocks above the ground (a low stratus), so the base clamp
 * in the mesher (CR5, CR11) must allow for it: the underside may reach below the base by {@link #MAX_DEPTH}.
 *
 * <p>The scud flag is set when the deck rains harder than 0.3 P0 (the rate is in mm per tick, as P0 is): rain under a deck
 * is then drawn as ragged scud below its base. The boundary is strict, as the design table states; a rate of exactly 0.3 P0
 * is not scud.
 *
 * <p>A deck is present when its slab has cover and a positive depth, and a low slab that is fog is not a deck. Clamped and
 * counted, never thrown on: a NaN height is sea level, a top below the base is raised to the base, and a NaN rate is zero.
 */
public final class DeckField {
    /** Lump wavelengths in blocks: 420, 170 and 61. */
    public static final double[] WAVELENGTHS = {420, 170, 61};

    /** Weights of the three octaves, summing to 1. */
    public static final double[] WEIGHTS = {0.5, 0.3, 0.2};

    /** The deepest a lump hangs below the base, in blocks. */
    public static final double MAX_DEPTH = 16;

    /** Scud when the deck rain rate exceeds this fraction of P0. */
    public static final double SCUD_RATE_FRACTION = 0.3;

    private static final long SALT_DECK = 0x0DEC4B0FL;
    private static final AtomicLong CLAMPED = new AtomicLong();

    /** True when the slab is a deck: it has cover and a positive depth, and is not fog. */
    public final boolean present;

    /** Flat base of the deck in absolute Y. */
    public final double baseY;

    /** Flat top of the deck in absolute Y, at or above {@link #baseY}. */
    public final double topY;

    /** True when the deck rains hard enough to drop scud (rate above {@link #SCUD_RATE_FRACTION} P0). */
    public final boolean scud;

    private DeckField(boolean present, double baseY, double topY, boolean scud) {
        this.present = present;
        this.baseY = baseY;
        this.topY = topY;
        this.scud = scud;
    }

    /**
     * A deck with the given flat base and top. {@code present} is false for an empty slab, which has no lumps.
     * {@code rateMmPerTick} is the deck's rain rate, used for the scud flag.
     */
    public static DeckField of(double baseY, double topY, boolean present, double rateMmPerTick) {
        double base = height(baseY);
        double top = height(topY);
        if (top < base) {
            top = base;
            CLAMPED.incrementAndGet();
        }
        double rate = Double.isNaN(rateMmPerTick) || rateMmPerTick < 0 ? 0 : rateMmPerTick;
        boolean scud = rate > SCUD_RATE_FRACTION * CloudGeometry.P0;
        return new DeckField(present && top > base, base, top, scud);
    }

    /**
     * The deck of one layer of {@code stack}: 0 low, 1 mid, 2 high ({@link CloudSource}'s group indices). Under the
     * nimbostratus flag the one deep deck is the <em>mid</em> slab, from the low base to the mid top (LayerStack, which
     * stores the nimbostratus base in the mid slab), so the mid group returns it and the low group is no deck: the low
     * stratus lies inside that deck, and drawing both would coincide. A group out of range is no deck, and is counted.
     */
    public static DeckField ofLayer(LayerStack stack, int layerGroup, double rateMmPerTick) {
        switch (layerGroup) {
            case CloudSource.GROUP_LOW:
                if (stack.lowType == LayerStack.FOG || stack.nimbostratus) {
                    return of(stack.lowBaseY, stack.lowTopY, false, rateMmPerTick);
                }
                return of(stack.lowBaseY, stack.lowTopY, stack.lowCover > 0, rateMmPerTick);
            case CloudSource.GROUP_MID:
                // With the nimbostratus flag, midCover is set (CloudGeometry sets the flag only when the mid cover is positive).
                return of(stack.midBaseY, stack.midTopY, stack.midCover > 0, rateMmPerTick);
            case CloudSource.GROUP_HIGH:
                return of(stack.highBaseY, stack.highTopY, stack.highCover > 0, rateMmPerTick);
            default:
                CLAMPED.incrementAndGet();
                return of(0, 0, false, rateMmPerTick);
        }
    }

    /**
     * Lump depth at (x, z) in blocks, in [0, {@link #MAX_DEPTH}]. Zero for an absent deck. A non-finite coordinate reads
     * the origin and is counted.
     */
    public double lumpDepth(double x, double z) {
        if (!present) {
            return 0;
        }
        return MAX_DEPTH * lumpNoise(x, z);
    }

    /** Underside of the lumps at (x, z), absolute Y: the base less the lump depth. Equal to the base for an absent deck. */
    public double undersideY(double x, double z) {
        return baseY - lumpDepth(x, z);
    }

    /**
     * The weighted sum of the three octaves at (x, z), in [0, 1]. The lattice is in the coordinates given (cloud space, see
     * the class note), so it is the same in every tile that uses the same frame.
     */
    public static double lumpNoise(double x, double z) {
        double fx = finiteOrZero(x);
        double fz = finiteOrZero(z);
        double sum = 0;
        for (int k = 0; k < WAVELENGTHS.length; k++) {
            sum += WEIGHTS[k] * valueNoise(fx, fz, WAVELENGTHS[k], SALT_DECK + k);
        }
        return AtmosMath.clamp(sum, 0, 1);
    }

    /** Number of inputs that were replaced or clamped since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    private static double valueNoise(double x, double z, double wavelength, long seed) {
        double gx = x / wavelength;
        double gz = z / wavelength;
        double ix = Math.floor(gx);
        double iz = Math.floor(gz);
        double tx = smoothstep(gx - ix);
        double tz = smoothstep(gz - iz);
        long i = (long) ix;
        long k = (long) iz;
        double a = lattice(seed, i, k);
        double b = lattice(seed, i + 1, k);
        double c = lattice(seed, i, k + 1);
        double d = lattice(seed, i + 1, k + 1);
        return lerp(lerp(a, b, tx), lerp(c, d, tx), tz);
    }

    private static double lattice(long seed, long i, long k) {
        return CloudHash.unit(CloudHash.hash(seed, i, k));
    }

    private static double smoothstep(double t) {
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double height(double y) {
        if (Double.isNaN(y)) {
            CLAMPED.incrementAndGet();
            return CloudGeometry.SEA_Y;
        }
        double clamped = AtmosMath.clamp(y, CloudGeometry.MIN_Y, CloudGeometry.Y_MAX);
        if (clamped != y) {
            CLAMPED.incrementAndGet();
        }
        return clamped;
    }

    private static double finiteOrZero(double v) {
        if (Double.isFinite(v)) {
            return v;
        }
        CLAMPED.incrementAndGet();
        return 0;
    }
}
