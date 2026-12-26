package org.realisticworldgen.client.clouds.gpu;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The std140 layout of the {@code CloudMarch} uniform block of style C's march (CLOUD-RENDERER.md 2.4; the spike's
 * {@code rwg_cloud_march.fsh}): a mat4 and three vec4, 112 bytes.
 *
 * <pre>
 * offset  member        contents
 *   0     InvViewProj   mat4, clip to camera-relative world (blocks), column-major
 *  64     CameraPos     xyz camera world position modulo 65536 (precision); w march step cap
 *  80     FieldOrigin   xy world XZ of layer-map texel (0, 0); z blocks per texel; w texels across
 *  96     DriftAndTier  xy drift (reference mode: the cumulus noise offset; game mode: the deck noise drift,
 *                       wrapped); z reserved (the pipeline selects the mode); w game-mode density scale 0..1
 * </pre>
 *
 * <p>{@link #precisionOrigin} gives the modulo-65536 value for both the camera and the field origin, so the two stay in
 * one frame. This class only lays the values out. It touches no GPU object, and every value is clamped or replaced and
 * counted ({@link #clampedInputs()}), never thrown on.
 */
public final class CloudMarchUniform {
    /** Byte offsets of the four members, in declaration order. */
    public static final int OFFSET_INV_VIEW_PROJ = 0;
    public static final int OFFSET_CAMERA_POS = 64;
    public static final int OFFSET_FIELD_ORIGIN = 80;
    public static final int OFFSET_DRIFT_AND_TIER = 96;
    /** The block's size in bytes: 64 for the matrix plus three vec4. */
    public static final int SIZE = 112;
    /** Member names as the shader declares them, in order. */
    public static final String[] MEMBERS = {"InvViewProj", "CameraPos", "FieldOrigin", "DriftAndTier"};
    /** The uniform block's name in the shader and in the bind group layout. */
    public static final String BLOCK = "CloudMarch";
    /** The precision modulus for camera and field origin (CameraPos.xyz). */
    public static final double PRECISION = 65536.0;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private CloudMarchUniform() {}

    /** The plain values of one march frame. {@code invViewProj} is 16 floats, column-major. */
    public static final class Values {
        public final float[] invViewProj = new float[16];
        public float cameraX, cameraY, cameraZ, stepCap;
        public float originX, originZ, blocksPerTexel, texelsAcross;
        public float driftX, driftZ, mode, densityScale = 1;

        /** The 28 floats in block order (the matrix, then the three vec4: CameraPos, FieldOrigin, DriftAndTier). */
        public float[] toArray() {
            float[] a = new float[SIZE / 4];
            System.arraycopy(invViewProj, 0, a, 0, 16);
            a[16] = cameraX;
            a[17] = cameraY;
            a[18] = cameraZ;
            a[19] = stepCap;
            a[20] = originX;
            a[21] = originZ;
            a[22] = blocksPerTexel;
            a[23] = texelsAcross;
            a[24] = driftX;
            a[25] = driftZ;
            a[26] = mode;
            a[27] = densityScale;
            return a;
        }
    }

    /**
     * Writes {@code v} at the buffer's position in std140 order and leaves the position after the block. Non-finite
     * values become 0 and are counted.
     */
    public static void write(ByteBuffer out, Values v) {
        float[] m = v.invViewProj;
        for (int i = 0; i < 16; i++) {
            out.putFloat(finite(m[i]));
        }
        out.putFloat(finite(v.cameraX)).putFloat(finite(v.cameraY)).putFloat(finite(v.cameraZ)).putFloat(finite(v.stepCap));
        out.putFloat(finite(v.originX)).putFloat(finite(v.originZ)).putFloat(finite(v.blocksPerTexel)).putFloat(finite(v.texelsAcross));
        out.putFloat(finite(v.driftX)).putFloat(finite(v.driftZ)).putFloat(finite(v.mode)).putFloat(finite(v.densityScale));
    }

    /**
     * The value that {@code CameraPos.xyz} and {@code FieldOrigin.xy} both carry: the world coordinate taken modulo
     * {@link #PRECISION}, in [0, 65536). A non-finite input gives 0 and is counted.
     */
    public static double precisionOrigin(double world) {
        if (!Double.isFinite(world)) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        double m = world - PRECISION * Math.floor(world / PRECISION);
        if (m >= PRECISION) {
            m = 0;
        }
        return m;
    }

    /** Number of inputs that were replaced since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    private static float finite(float v) {
        if (Float.isFinite(v)) {
            return v;
        }
        CLAMPED.incrementAndGet();
        return 0f;
    }
}
