package org.realisticworldgen.client.clouds.gpu;

import javax.imageio.ImageIO;
import java.io.IOException;

/**
 * The blue-noise ranks of {@code rwg_cloud_mesh.fsh} (CL-9). A fading cloud face keeps a pixel when its rank is inside the face's keep
 * band, so a fade is a fine per-pixel see-through screen door, never a cell-sized square. The pattern depends on the pixel only:
 * it is the same every frame, so a face at a steady fade level does not shimmer.
 */
public final class CloudPixelNoise {
    private CloudPixelNoise() {}

    /** The noise of pixel {@code (x, y)} in [0, 1) (the shader's {@code pixelNoise} of {@code gl_FragCoord.xy}, floored). */
    public static float at(int x, int y) {
        return (RANKS[(y & 255) * 256 + (x & 255)] + .5f) / 65536f;
    }

    // CPU previews only. In game the renderer binds the texture directly and ALL is inlined.
    private static final char[] RANKS = readRanks();

    private static char[] readRanks() {
        try (var input = CloudPixelNoise.class.getResourceAsStream("/assets/realistic_worldgen/textures/environment/cloud_noise.png")) {
            if (input == null) throw new IOException("Missing cloud noise");
            var image = ImageIO.read(input);
            char[] ranks = new char[256 * 256];
            for (int i = 0; i < ranks.length; i++) ranks[i] = (char) image.getRGB(i & 255, i >>> 8);
            return ranks;
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** The keep band's upper end meaning "every noise value": any value above 1. */
    public static final float ALL = 2f;
}
