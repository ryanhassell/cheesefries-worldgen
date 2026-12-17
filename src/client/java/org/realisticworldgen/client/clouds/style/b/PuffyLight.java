package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.FaceLightTerms;
import org.realisticworldgen.client.clouds.PackedFace;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Style B baked light (CLOUD-RENDERER.md 2.3, task CR14): the candidate's light march and shading (clouds/style-b, STYLE.md
 * section 3 and its colour keyframe table; {@code PuffyMesher} in branch {@code clouds/style-b}). For each voxel it gives the
 * sun or moon length marched through the cloud, the length marched straight up, and then one flat colour per face and the
 * 4-bit thinness toward the light that the shader's silver lining uses.
 *
 * <ul>
 *   <li><b>Light march.</b> Steps of one voxel, doubling every 12 steps, from half a voxel out, counting the steps that
 *       hit cloud. The range is 90 blocks for cumulus, 220 for deck and scud, and 700 for storm. When the light is below the
 *       horizon (its Y is at most -0.05) the sun length is the full range, as the candidate does.</li>
 *   <li><b>Transmittance.</b> {@code T = exp(-sigma * L)}, quantised to 8 levels. The sigma per block is the shape's own (cumulus
 *       0.055, deck 0.012, scud 0.03, storm 0.010), set by {@link PuffyShapes}.</li>
 *   <li><b>Direct light.</b> {@code light * T * max(0, 0.4 + 0.6 n.L)}.</li>
 *   <li><b>Ambient by face.</b> Tops take the top colour. Sides take the side colour times {@code 0.55 + 0.45 * occlusion}, with
 *       occlusion quantised to 6 levels. Undersides take the bottom colour times a 12-level base darkness, with a floor of 0.42
 *       for decks and storms (0.55 for cumulus), and storm undersides a further 0.78.</li>
 *   <li><b>Corners.</b> Each occupied voxel at the four edges of a face takes 7% off.</li>
 *   <li><b>Face factors.</b> X faces 0.95, Y faces 1.0, Z faces 0.90. Storm albedo steps from 0.66 to 1.0 in 4 steps up to 62%
 *       of the storm's height.</li>
 *   <li><b>Thinness.</b> {@code round(15 * exp(-0.6 * sigma * L))} in 0..15, stored in {@link PackedFace}'s 4 bits. The silver
 *       lining is not baked: it depends on the camera, so the shader computes it from the thinness, the live light direction and
 *       {@link Palette#silverGain()}.</li>
 *   <li><b>Colour keyframes.</b> The candidate's four rows (day, sunset at 6 degrees, steady rain, night under the full moon),
 *       blended by sun elevation and then toward rain by the local rain level (see {@link #palette}).</li>
 * </ul>
 *
 * <p>"N levels" means the value is rounded to a multiple of 1/N, as the candidate's {@code quant} does. The candidate's code is
 * the truth where its prose and code differ, so this class rounds exactly as {@code Math.round(v * N) / N}.
 *
 * <p>Pure: imports only {@code java.*}, {@link PackedFace} and this package. Nothing throws on a numeric range: a bad input is
 * clamped (or replaced by a neutral value) and counted in {@link #clampedInputs()}.
 */
public final class PuffyLight {
    /** Light range per kind, blocks: cumulus 90, deck and scud 220, storm 700 (the candidate's values). */
    static final double RANGE_CUMULUS = 90;
    static final double RANGE_DECK = 220;
    static final double RANGE_STORM = 700;

    /** Sun elevations, degrees, that bound the keyframe blend (the candidate's table names 6 degrees for sunset). */
    public static final double NIGHT_DEG = -6;
    public static final double SUNSET_DEG = 6;
    public static final double DAY_DEG = 30;

    /** Largest sigma accepted, per block (the densest kind is about 0.055). Larger values are clamped and counted. */
    static final double SIGMA_MAX = 1;

    /** The colour keyframe rows (STYLE.md, colour keyframes, linear 0 to 1). */
    public static final Palette DAY = new Palette(
            new Rgb(1.00, 0.98, 0.93), new Rgb(0.42, 0.45, 0.52), new Rgb(0.70, 0.73, 0.80), new Rgb(0.58, 0.61, 0.67), 0.6);
    public static final Palette SUNSET = new Palette(
            new Rgb(1.00, 0.62, 0.34), new Rgb(0.40, 0.38, 0.50), new Rgb(0.36, 0.34, 0.46), new Rgb(0.64, 0.44, 0.38), 2.6);
    public static final Palette RAIN = new Palette(
            new Rgb(0.85, 0.87, 0.90), new Rgb(0.50, 0.52, 0.56), new Rgb(0.38, 0.40, 0.44), new Rgb(0.62, 0.65, 0.70), 0);
    public static final Palette NIGHT = new Palette(
            new Rgb(0.50, 0.56, 0.72), new Rgb(0.055, 0.065, 0.095), new Rgb(0.050, 0.058, 0.085),
            new Rgb(0.040, 0.046, 0.064), 1.1);

    private static final AtomicLong CLAMPED = new AtomicLong();

    private PuffyLight() {}

    /** Number of inputs (or sub-inputs) that were replaced or clamped since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    /** The voxel state at a point, as {@link PuffyVoxeliser#stateAt} has it, so a voxeliser can be passed directly. */
    @FunctionalInterface
    public interface Occupancy {
        byte stateAt(double x, double y, double z);
    }

    /** A linear colour, 0 to 1 per channel. */
    public record Rgb(double r, double g, double b) {
        static Rgb mix(Rgb a, Rgb b, double t) {
            return new Rgb(lerp(a.r(), b.r(), t), lerp(a.g(), b.g(), t), lerp(a.b(), b.b(), t));
        }
    }

    /** One light state: the key light, the top, side and bottom ambient colours, and the silver gain (for the shader). */
    public record Palette(Rgb light, Rgb top, Rgb side, Rgb bottom, double silverGain) {
        static Palette mix(Palette a, Palette b, double t) {
            return new Palette(Rgb.mix(a.light(), b.light(), t), Rgb.mix(a.top(), b.top(), t),
                    Rgb.mix(a.side(), b.side(), t), Rgb.mix(a.bottom(), b.bottom(), t),
                    lerp(a.silverGain(), b.silverGain(), t));
        }
    }

    /**
     * One cloud object's optics and frame. Sigma per block comes from the shape's kind; {@code baseY} and {@code maxY} bound
     * the storm albedo steps. Invalid fields are replaced by neutral values and counted.
     */
    public record Material(int kind, double sigma, double albedo, double baseY, double maxY) {
        public Material {
            if (kind < PuffyShapes.CUMULUS || kind > PuffyShapes.STORM) {
                CLAMPED.incrementAndGet();
                kind = PuffyShapes.DECK;
            }
            sigma = clampTo(sigma, 0, SIGMA_MAX, 0);
            albedo = clampTo(albedo, 0, 1, 1);
            baseY = clampTo(baseY, -PuffyVoxeliser.COORDINATE_MAX, PuffyVoxeliser.COORDINATE_MAX, 0);
            maxY = clampTo(maxY, -PuffyVoxeliser.COORDINATE_MAX, PuffyVoxeliser.COORDINATE_MAX, 0);
        }

        /** The material of a shape from {@link PuffyShapes}. */
        public static Material of(PuffyShapes.Shape s) {
            return new Material(s.kind, s.sigma, s.albedo, s.baseY, s.maxY);
        }
    }

    /**
     * The lengths of one voxel: the unit light direction it was marched with, the sun length (blocks of cloud toward the light)
     * and the length straight up (blocks of cloud above).
     */
    public record Lengths(double dirX, double dirY, double dirZ, double sun, double up) {}

    /** One face: its 24-bit colour (0xRRGGBB) and its 4-bit thinness (0..15), as {@link PackedFace} stores them. */
    public record FaceLight(int rgb, int thin) {}

    // ---- colour keyframes -----------------------------------------------------------------------------------------

    /**
     * The palette for a sun elevation in degrees and a local rain level. Day from {@link #DAY_DEG} up, sunset at
     * {@link #SUNSET_DEG}, the night row from {@link #NIGHT_DEG} down; the bands between blend with a smoothstep. The rain level
     * (0 to 1) then blends the whole palette toward {@link #RAIN}, and the silver gain goes to 0 with it.
     * A NaN elevation is the horizon (0), a NaN rain is 0; both are counted.
     */
    public static Palette palette(double sunElevationDeg, double rain) {
        return palette(sunElevationDeg, rain, 0);
    }

    /**
     * {@link #palette(double, double)} with the WX-9 overcast input (0 to 1, the same as {@link CloudPalette#light}): the top, side
     * and bottom ambient times {@code 1 - 0.55 overcast} and the silver gain times {@code 1 - overcast}; the key light is
     * unchanged. An overcast of 0 gives exactly the two-argument palette.
     */
    public static Palette palette(double sunElevationDeg, double rain, double overcast) {
        double oc = Double.isNaN(overcast) ? 0 : Math.max(0, Math.min(1, overcast));
        double e = clampTo(sunElevationDeg, -90, 90, 0);
        double r = clampTo(rain, 0, 1, 0);
        Palette clear;
        if (e >= DAY_DEG) {
            clear = DAY;
        } else if (e >= SUNSET_DEG) {
            clear = Palette.mix(SUNSET, DAY, smoothstep((e - SUNSET_DEG) / (DAY_DEG - SUNSET_DEG)));
        } else if (e >= NIGHT_DEG) {
            clear = Palette.mix(NIGHT, SUNSET, smoothstep((e - NIGHT_DEG) / (SUNSET_DEG - NIGHT_DEG)));
        } else {
            clear = NIGHT;
        }
        Palette mixed = Palette.mix(clear, RAIN, r);
        if (oc == 0) {
            return mixed;
        }
        double k = 1 - CloudPalette.OVERCAST_AMBIENT_CUT * oc;
        return new Palette(mixed.light(), scale(mixed.top(), k), scale(mixed.side(), k), scale(mixed.bottom(), k),
                mixed.silverGain() * (1 - oc));
    }

    private static Rgb scale(Rgb c, double k) {
        return new Rgb(c.r() * k, c.g() * k, c.b() * k);
    }

    // ---- light march ----------------------------------------------------------------------------------------------

    /**
     * The lengths of the voxel whose centre is (x, y, z) and whose size is {@code v} blocks: the sun length along the unit
     * direction {@code dir} (the sun, or the moon at night) and the length straight up. A null or zero or non-finite direction is
     * straight up; a non-finite centre is the origin; a size outside 1 to 64 is clamped. All counted.
     */
    public static Lengths lengths(Occupancy occ, Material m, double[] dir, double x, double y, double z, int v) {
        double[] d = unit(dir);
        double cx = finiteOr(x), cy = finiteOr(y), cz = finiteOr(z);
        int size = size(v);
        double range = range(m.kind());
        double sun = d[1] > -0.05 ? march(occ, cx, cy, cz, d[0], d[1], d[2], size, range) : range;
        double up = march(occ, cx, cy, cz, 0, 1, 0, size, range);
        return new Lengths(d[0], d[1], d[2], sun, up);
    }

    /**
     * The face {@code f} of the voxel with centre (x, y, z) and size {@code v}: the colour and thinness, given the voxel's
     * lengths. {@code f} follows {@link PuffyVoxeliser#DX} order: +X, -X, +Y, -Y, +Z, -Z. An out-of-range face is clamped and
     * counted. The corner count reads the occupancy at the face's four edge neighbours.
     */
    public static FaceLight faceLight(Occupancy occ, Material m, Lengths len,
                                      double x, double y, double z, int v, int f) {
        double cx = finiteOr(x), cy = finiteOr(y), cz = finiteOr(z);
        int size = size(v);
        int face = face(f);
        int ao = corners(occ, cx, cy, cz, size, face);
        return shadeFace(m, len, cx, cy, cz, size, face, ao);
    }

    static double march(Occupancy occ, double x, double y, double z, double dx, double dy, double dz, int v, double max) {
        double len = 0;
        double t = 0.5 * v;
        double step = v;
        int n = 0;
        while (t < max) {
            if (occ.stateAt(x + dx * t, y + dy * t, z + dz * t) != PuffyVoxeliser.EMPTY) {
                len += step;
            }
            t += step;
            if (++n % 12 == 0) {
                step *= 2;
            }
        }
        return len;
    }

    /** Occupied voxels at the four edges of face {@code f}, each in the layer just outside the face. Range 0 to 4. */
    static int corners(Occupancy occ, double cx, double cy, double cz, int v, int f) {
        int ax = f / 2;
        int ao = 0;
        for (int q = 0; q < 4; q++) {
            double ox = PuffyVoxeliser.DX[f] * v, oy = PuffyVoxeliser.DY[f] * v, oz = PuffyVoxeliser.DZ[f] * v;
            double sgn = q % 2 == 0 ? v : -v;
            boolean first = q < 2;
            if (ax == 0) {
                if (first) oy += sgn; else oz += sgn;
            } else if (ax == 1) {
                if (first) ox += sgn; else oz += sgn;
            } else {
                if (first) ox += sgn; else oy += sgn;
            }
            if (occ.stateAt(cx + ox, cy + oy, cz + oz) != PuffyVoxeliser.EMPTY) {
                ao++;
            }
        }
        return ao;
    }

    // ---- shading --------------------------------------------------------------------------------------------------

    /** The face colour and thinness, from the lengths and the corner count. Package-private so the tests reach each factor. */
    static FaceLight shadeFace(Material m, Lengths len, double cx, double cy, double cz, int v, int f, int ao) {
        double sun = transmittance(m.sigma(), len.sun());
        double ambK;
        if (PuffyVoxeliser.DY[f] > 0) {
            ambK = 1;
        } else if (PuffyVoxeliser.DY[f] < 0) {
            ambK = baseDarkness(m.kind(), len.up());
        } else {
            ambK = sideFactor(m.sigma(), len.up());
        }
        double faceY = cy + PuffyVoxeliser.DY[f] * 0.5 * v;
        int axis = f / 2;
        double faceShade = axis == 0 ? 0.95 : axis == 2 ? 0.90 : 1.0;
        double albedo = m.albedo();
        if (m.kind() == PuffyShapes.STORM) {
            albedo *= stormAlbedo(faceY, m.baseY(), m.maxY());
        }
        double a = albedo * faceShade * cornerFactor(ao);
        // CM-6: the colours (key, top/side/bottom ambient) and the diffuse term of the sun direction come from the frame
        // uniform every frame; the bytes keep only the geometry-dependent coefficients.
        return new FaceLight(FaceLightTerms.pack(a * ambK, a * sun, 0), thinness(m.sigma(), len.sun()));
    }

    /** {@code T = exp(-sigma * L)}, quantised to 8 levels. */
    static double transmittance(double sigma, double len) {
        return quant(StrictMath.exp(-sigma * len), 8);
    }

    /** Side ambient factor: {@code 0.55 + 0.45 * occlusion}, occlusion quantised to 6 levels. */
    static double sideFactor(double sigma, double up) {
        return 0.55 + 0.45 * quant(StrictMath.exp(-sigma * 0.45 * up), 6);
    }

    /**
     * Underside ambient factor: a 12-level base darkness, {@code 0.55 + 0.45 e} for cumulus and {@code 0.42 + 0.58 e} otherwise
     * with {@code e = exp(-up / darkScale)} (darkScale 75 cumulus, 85 deck, 260 storm), and storm undersides times 0.78.
     */
    static double baseDarkness(int kind, double up) {
        double darkScale = kind == PuffyShapes.CUMULUS ? 75 : kind == PuffyShapes.DECK ? 85 : 260;
        double base = kind == PuffyShapes.CUMULUS ? 0.55 : 0.42;
        double span = kind == PuffyShapes.CUMULUS ? 0.45 : 0.58;
        double k = quant(base + span * StrictMath.exp(-up / darkScale), 12);
        return kind == PuffyShapes.STORM ? k * 0.78 : k;
    }

    /** Corner factor: 7% off for each occupied edge neighbour, 0 to 4 of them. */
    static double cornerFactor(int ao) {
        return 1 - 0.07 * Math.max(0, Math.min(4, ao));
    }

    /** Storm albedo factor: 0.66 at the base to 1 from 62% of the height, in 4 steps. */
    static double stormAlbedo(double y, double baseY, double maxY) {
        double hf = Math.max(0, Math.min(1, (y - baseY) / Math.max(1, maxY - baseY)));
        return 0.66 + 0.34 * quant(hf < 0.62 ? hf / 0.62 : 1, 4);
    }

    /** Thinness toward the light, in 0..15: {@code round(15 * exp(-0.6 * sigma * L))}. */
    static int thinness(double sigma, double len) {
        long t = Math.round(PackedFace.MAX_THIN * StrictMath.exp(-0.6 * sigma * len));
        return (int) Math.max(0, Math.min(PackedFace.MAX_THIN, t));
    }

    /** Rounds to the nearest 1/steps, as the candidate does ({@code Math.round(v * steps) / steps}). */
    static double quant(double v, int steps) {
        return Math.round(v * steps) / (double) steps;
    }

    /** Sun length range, blocks, for a kind: cumulus 90, deck and scud 220, storm 700. */
    static double range(int kind) {
        return kind == PuffyShapes.CUMULUS ? RANGE_CUMULUS : kind == PuffyShapes.DECK ? RANGE_DECK : RANGE_STORM;
    }

    static int pack(double r, double g, double b) {
        return (channel(r) << 16) | (channel(g) << 8) | channel(b);
    }

    /** One 8-bit channel. Colours above 1 (a bright key light on a bright albedo) clamp quietly; they are not an error. */
    static int channel(double v) {
        if (!(v > 0)) {
            return 0;
        }
        if (v >= 1) {
            return 255;
        }
        return (int) Math.round(v * 255);
    }

    // ---- input guards --------------------------------------------------------------------------------------------

    private static double[] unit(double[] dir) {
        if (dir == null || dir.length < 3 || !Double.isFinite(dir[0]) || !Double.isFinite(dir[1]) || !Double.isFinite(dir[2])) {
            CLAMPED.incrementAndGet();
            return new double[]{0, 1, 0};
        }
        double len = Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
        if (!(len > 1e-12) || !Double.isFinite(len)) {
            CLAMPED.incrementAndGet();
            return new double[]{0, 1, 0};
        }
        return new double[]{dir[0] / len, dir[1] / len, dir[2] / len};
    }

    private static int size(int v) {
        if (v < 1 || v > PuffyVoxeliser.TILE) {
            CLAMPED.incrementAndGet();
            return Math.max(1, Math.min(PuffyVoxeliser.TILE, v));
        }
        return v;
    }

    private static int face(int f) {
        if (f < 0 || f > 5) {
            CLAMPED.incrementAndGet();
            return Math.max(0, Math.min(5, f));
        }
        return f;
    }

    private static double finiteOr(double v) {
        if (!Double.isFinite(v)) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        return v;
    }

    /** Clamps to [lo, hi]; NaN gives {@code neutral}. Every replacement is counted. */
    static double clampTo(double v, double lo, double hi, double neutral) {
        if (Double.isNaN(v)) {
            CLAMPED.incrementAndGet();
            return neutral;
        }
        if (v < lo) {
            CLAMPED.incrementAndGet();
            return lo;
        }
        if (v > hi) {
            CLAMPED.incrementAndGet();
            return hi;
        }
        return v;
    }

    /** Linear blend, exact at both ends: {@code t = 0} is {@code a} and {@code t = 1} is {@code b}, bit for bit. */
    static double lerp(double a, double b, double t) {
        return (1 - t) * a + t * b;
    }

    static double smoothstep(double t) {
        double c = Math.max(0, Math.min(1, t));
        return c * c * (3 - 2 * c);
    }
}
