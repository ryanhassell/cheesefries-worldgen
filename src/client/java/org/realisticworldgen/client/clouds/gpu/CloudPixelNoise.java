package org.realisticworldgen.client.clouds.gpu;

/**
 * The fade noise of {@code rwg_cloud_mesh.fsh} (CLOUD-LIVE.md CL-9), mirrored with float arithmetic: interleaved gradient
 * noise of the integer screen pixel (Jimenez 2014). A fading cloud face keeps a pixel when this noise is inside the face's keep
 * band, so a fade is a fine per-pixel see-through screen door, never a cell-sized square. The pattern depends on the pixel only:
 * it is the same every frame, so a face at a steady fade level does not shimmer.
 */
public final class CloudPixelNoise {
    private CloudPixelNoise() {}

    /** The noise of pixel {@code (x, y)} in [0, 1) (the shader's {@code pixelNoise} of {@code gl_FragCoord.xy}, floored). */
    public static float at(int x, int y) {
        float f = 0.06711056f * x + 0.00583715f * y;
        f -= (float) Math.floor(f);
        float n = 52.9829189f * f;
        n -= (float) Math.floor(n);
        return n < 1f ? n : 0f;
    }

    /** The keep band's upper end meaning "every noise value": any value above 1. */
    public static final float ALL = 2f;
}
