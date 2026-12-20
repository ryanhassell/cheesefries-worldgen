package org.realisticworldgen.client.clouds.style.c;

import java.util.Arrays;

import static org.realisticworldgen.client.clouds.style.c.SoftFieldPack.*;

/** Two deck pages share one texture. Upload the new page once and let the sampler do the spatial filtering. */
final class StyleCDeckBlend {
    static final long BLEND_TICKS = StyleCScene.PACK_TICKS / 2;
    private static final short DECK = Float.floatToFloat16(TYPE_DECK);
    private static final short PRESENT = Float.floatToFloat16(1);
    private StyleCDeckBlend() {}

    /**
     * Worker only. Heights are present only in deck texels. The filtered alpha counts their weight so an
     * edge next to clear air, cumulus or fog never interpolates the deck base towards the ground.
     */
    static short[] encode(short[] layers) {
        short[] page = new short[layers.length];
        for (int i = 0; i < layers.length; i += 4) {
            if (layers[i + 3] == DECK && layers[i + 2] != 0) {
                page[i] = layers[i];
                page[i + 1] = layers[i + 1];
                page[i + 2] = layers[i + 2];
                page[i + 3] = PRESENT;
            }
        }
        return page;
    }

    /** Both grids sit on the same cloud-space lattice even when the camera, drift and precision frame move. */
    static void apply(SoftMarchReference.Frame frame, int page, StyleCScene.Pack current,
                      StyleCScene.Pack previous, double age) {
        frame.deckPage = page;
        if (previous == null || !(age >= 0 && age < BLEND_TICKS) || previous.sourceId != current.sourceId) return;
        frame.previousTexelX = Math.rint((current.layerOriginX - current.driftX
                - (previous.layerOriginX - previous.driftX)) / BLOCKS_PER_TEXEL);
        frame.previousTexelZ = Math.rint((current.layerOriginZ - current.driftZ
                - (previous.layerOriginZ - previous.driftZ)) / BLOCKS_PER_TEXEL);
        double t = age / BLEND_TICKS;
        frame.deckWeight = t * t * (3 - 2 * t);
        frame.previousLayers = previous.layers;
        frame.groundShade = previous.groundShade + frame.deckWeight * (current.groundShade - previous.groundShade);
        if (!Double.isFinite(previous.deckLow)) return;
        // The new field can be completely empty. Keep the old deck in the ray's slab and vertical skip bounds.
        double bottom = previous.deckLow - StyleCScene.SLAB_MARGIN_BELOW, top = previous.deckHigh + 12;
        if (frame.deckBandHigh < frame.deckBandLow) {
            frame.deckBandLow = bottom;
            frame.deckBandHigh = top;
        } else {
            frame.deckBandLow = Math.min(frame.deckBandLow, bottom);
            frame.deckBandHigh = Math.max(frame.deckBandHigh, top);
        }
        top = previous.deckHigh + StyleCScene.SLAB_MARGIN_ABOVE;
        if (frame.fieldYMax < frame.fieldYMin) {
            frame.slabLowest = frame.fieldYMin = bottom;
            frame.fieldYMax = top;
        } else {
            frame.slabLowest = Math.min(frame.slabLowest, bottom);
            frame.fieldYMin = Math.min(frame.fieldYMin, bottom);
            frame.fieldYMax = Math.max(frame.fieldYMax, top);
        }
    }

    /** CPU mirror of the live atlas's two linear samples per slab followed by normalization. */
    static void column(short[] current, SoftMarchReference.Frame f, double x, double z, double[] out) {
        Arrays.fill(out, 0);
        double px = x + f.previousTexelX, pz = z + f.previousTexelZ;
        boolean blend = f.previousLayers != null && f.deckWeight < 1 && px >= 0 && pz >= 0
                && px < HALF_TEXELS && pz < LAYER_HEIGHT;
        sample(current, x, z, blend ? f.deckWeight : 1, out);
        if (blend) sample(f.previousLayers, px, pz, 1 - f.deckWeight, out);
        for (int i = 0; i <= 4; i += 4) {
            if (out[i + 3] > 0 && out[i + 2] > 0) {
                out[i] /= out[i + 3];
                out[i + 1] /= out[i + 3];
                out[i + 3] = TYPE_DECK;
            }
        }
    }

    private static void sample(short[] layers, double x, double z, double weight, double[] out) {
        double u = Math.clamp(x - .5, 0, HALF_TEXELS - 1);
        double v = Math.clamp(z - .5, 0, LAYER_HEIGHT - 1);
        int ix = (int) u, iz = (int) v;
        double fx = u - ix, fz = v - iz;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                double w = weight * (dx == 0 ? 1 - fx : fx) * (dz == 0 ? 1 - fz : fz);
                if (!(w > 0)) continue;
                for (int h = 0; h < 2; h++) {
                    int at = ((iz + dz) * LAYER_WIDTH + h * HALF_TEXELS + ix + dx) * 4;
                    if (layers[at + 3] != DECK || layers[at + 2] == 0) continue;
                    int i = h * 4;
                    for (int k = 0; k < 3; k++) out[i + k] += w * Float.float16ToFloat(layers[at + k]);
                    out[i + 3] += w;
                }
            }
        }
    }
}
