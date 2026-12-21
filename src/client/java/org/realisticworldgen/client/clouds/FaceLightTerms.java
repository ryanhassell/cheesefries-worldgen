package org.realisticworldgen.client.clouds;

/**
 * The light-independent terms a cloud face carries in the 24 colour bits of {@link PackedFace} (CLOUD-MAP.md 2.7, CM-6),
 * and the CPU mirror of the vertex shader that turns them into a colour every frame.
 *
 * <p>Before CM-6 a face baked an RGB that already contained the camera (style A's forward-scatter rim), the day time and
 * the rain, so a rebuild after the camera moved or the sun moved re-coloured every kept face. Now the three bytes are:
 *
 * <pre>
 * bits 24-31 (the R byte)  ambient coefficient: face factor x occlusion (x underside darkness)        0..1
 * bits 16-23 (the G byte)  key coefficient: the transmittance toward the light (x albedo, x underside)  0..1
 * bits  8-15 (the B byte)  bounce coefficient: the underside lift, style A only                        0..1
 * </pre>
 *
 * <p>The shader (and {@link #lit}) composes, with the frame's colours:
 * {@code ambientColour(direction) * ambient + keyColour * key * max(0, slope * (n . L) + offset) + bounceColour * bounce},
 * then adds the silver-lining rim: style A scales its lobe by the key byte (so the rim keeps the transmittance the bake used
 * to multiply it by), style B by the thinness bits (style A also sets those, from the key byte, for the far tiles a
 * style B frame draws). The sun
 * direction, the key and ambient colours, the rain and the camera therefore never reach the bytes; only the
 * transmittance does, keyed by the sun elevation in 4-degree steps ({@code StyleAMesher.Frame}).
 *
 * <p>Pure: imports nothing but {@code java.*}. The constants below are mirrored by {@code rwg_cloud_mesh.vsh}.
 */
public final class FaceLightTerms {
    /** Style A's diffuse: {@code 0.62 * max(0, (n.L + 0.4) / 1.4)} as slope and offset of {@code n.L}. */
    public static final double A_SLOPE = 0.62 / 1.4;
    public static final double A_OFFSET = 0.62 * 0.4 / 1.4;
    /** Style B's diffuse: {@code max(0, 0.4 + 0.6 n.L)} (PuffyLight). */
    public static final double B_SLOPE = 0.6;
    public static final double B_OFFSET = 0.4;

    private FaceLightTerms() {}

    /** One 8-bit coefficient from 0..1 (clamped, rounded). */
    public static int byteOf(double coefficient) {
        if (!(coefficient > 0)) {
            return 0;
        }
        return coefficient >= 1 ? 255 : (int) Math.round(coefficient * 255);
    }

    /** The three coefficients (each 0..1) as the 24 colour bits {@code 0xAAKKBB}. */
    public static int pack(double ambient, double key, double bounce) {
        return byteOf(ambient) << 16 | byteOf(key) << 8 | byteOf(bounce);
    }

    public static int ambientByte(int rgb) {
        return rgb >> 16 & 255;
    }

    public static int keyByte(int rgb) {
        return rgb >> 8 & 255;
    }

    public static int bounceByte(int rgb) {
        return rgb & 255;
    }

    /**
     * Style A's silver-lining thinness from the key byte: {@code round(15 * key)}, so the shader's rim carries the same
     * transmittance the bake used to multiply it by.
     */
    public static int thinFromKey(int rgb) {
        return (keyByte(rgb) * PackedFace.MAX_THIN + 127) / 255;
    }

    /** The colours of one frame (what the {@code CloudFrame} uniform carries), linear 0..n per channel. */
    public record Env(boolean styleB, double[] key, double[] top, double[] side, double[] bottom, double[] bounce,
                      double rimGain) {

        /** Style A: one ambient colour for every class (the face factor is in the byte) and the underside bounce. */
        public static Env styleA(CloudPalette.Light l) {
            double[] amb = {l.ambientR(), l.ambientG(), l.ambientB()};
            return new Env(false, new double[] {l.keyR(), l.keyG(), l.keyB()}, amb, amb, amb,
                    new double[] {l.bounceR(), l.bounceG(), l.bounceB()}, l.rimStrength());
        }
    }

    /**
     * The vertex shader's colour for one face, before the flash and the haze: linear per channel, clamped to 1.
     *
     * @param rgb       the 24 colour bits of the face
     * @param direction vanilla Direction 3D value (0 down, 1 up, 2..5 sides)
     * @param thin      the face's thinness bits (0..15)
     * @param light     the unit vector toward the key light
     * @param cosView   the cosine between the view ray to the face centre and {@code light}, floored at 0 by the caller
     */
    public static double[] lit(int rgb, int direction, int thin, Env env, double[] light, double cosView) {
        double[][] normals = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        double[] n = normals[Math.max(0, Math.min(5, direction))];
        double[] amb = direction == 1 ? env.top() : direction == 0 ? env.bottom() : env.side();
        double slope = env.styleB() ? B_SLOPE : A_SLOPE, offset = env.styleB() ? B_OFFSET : A_OFFSET;
        double diffuse = Math.max(0, (n[0] * light[0] + n[1] * light[1] + n[2] * light[2]) * slope + offset);
        double a = ambientByte(rgb) / 255.0, k = keyByte(rgb) / 255.0, b = bounceByte(rgb) / 255.0;
        double c = Math.max(0, cosView), t = thin / (double) PackedFace.MAX_THIN;
        double rim = env.styleB()
                ? Math.floor(t * Math.pow(c, 14) * 4 + 0.5) / 4 * env.rimGain()
                : k * (1.15 * Math.pow(c, 24) + 0.18 * Math.pow(c, 3)) * env.rimGain();
        // Style A normally has identical ambient colours. Weather adds up to
        // 0.18 red to the underside in dry daylight. Match that existing lift
        // without changing the uniform layout or requiring the optional mod.
        double lift = env.styleB() || direction == 0 ? 0
                : Math.clamp((env.bottom()[0] - env.top()[0]) / .18, 0, 1);
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = amb[i] * a + env.key()[i] * (k * diffuse + rim) + env.bounce()[i] * b;
            double original = Math.clamp(v, 0, 1);
            out[i] = original;
            if (lift > 0) {
                double side = direction == 1 ? v : v * (.94 + .03 * i);
                double excess = Math.max(0, side - .76);
                double soft = Math.min(.76, side) + .24 * excess / (.24 + excess);
                out[i] = original + lift * (soft - original);
            }
        }
        return out;
    }

    /** The repeating 256-square lattice stored in cloud_noise.png. */
    static int texel(int x, int z) {
        int v = ((x & 255) | ((z & 255) << 8)) + 0x9e3779b9;
        v = (v ^ v >>> 16) * 0x7feb352d;
        v = (v ^ v >>> 15) * 0x846ca68b;
        return (v ^ v >>> 16) & 255;
    }

    private static double value(double x, double z) {
        int i = (int) Math.floor(x), j = (int) Math.floor(z);
        double u = x - i, v = z - j;
        return ((texel(i, j) * (1 - u) + texel(i + 1, j) * u) * (1 - v)
                + (texel(i, j + 1) * (1 - u) + texel(i + 1, j + 1) * u) * v) / 255;
    }

    public static double mottle(double x, double z) {
        return .88 + .24 * (.66 * value(x / 24, z / 24) + .34 * value(x / 7, z / 7));
    }

    /** Style A body fragment, in blocks before wind drift, with no flash or haze. */
    public static double[] lit(int rgb, int direction, int thin, Env env, double[] light, double cosView,
                               double cloudX, double cloudZ) {
        double[] color = lit(rgb, direction, thin, env, light, cosView);
        if (direction == CloudPalette.FACE_DOWN && !env.styleB()) {
            double gain = mottle(cloudX, cloudZ);
            for (int i = 0; i < 3; i++) color[i] = Math.min(1, color[i] * gain);
        }
        return color;
    }

    /** {@link #lit} as 0xRRGGBB, for the CPU previews (flash 0). */
    public static int litRgb(int rgb, int direction, int thin, Env env, double[] light, double cosView) {
        double[] c = lit(rgb, direction, thin, env, light, cosView);
        return (int) Math.round(c[0] * 255) << 16 | (int) Math.round(c[1] * 255) << 8 | (int) Math.round(c[2] * 255);
    }
}
