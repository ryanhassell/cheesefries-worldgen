package org.realisticworldgen.client.clouds;

import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.AtmosMicrophysics;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

/**
 * One column's cloud layers as the cloud renderer reads them (CLOUD-RENDERER design 1.2). It mirrors the cloud fields of
 * {@code WeatherSample} (ATMOSPHERE-DESIGN 4.1): three slabs, a fog top and the nimbostratus flag. A slab with no cover
 * has base = top = the ground and cover 0.
 *
 * <p>Mutable and reusable, like the sample it mirrors. Pure: it imports only {@code java.*} and the planet's atmosphere
 * package, so it runs in focused tests without Minecraft.
 */
public final class LayerStack {
    /** Low-cloud types, the ordinals of ATMOSPHERE-DESIGN 2.6 and {@code AtmosMicrophysics.LowType}. */
    public static final byte NONE = 0;
    public static final byte FOG = 1;
    public static final byte STRATUS = 2;
    public static final byte STRATOCUMULUS = 3;
    public static final byte CUMULUS = 4;

    /** Low-cloud type (one of the constants above). */
    public byte lowType;
    /** Low slab: base, top and cover. For {@link #FOG} the cover is the fog strength 0 to 1. */
    public float lowBaseY, lowTopY, lowCover;
    /**
     * Mid slab (altostratus, or nimbostratus when {@link #nimbostratus} is set). Under the nimbostratus flag this slab is
     * the one deep deck: its base is the stratus (low) base and its top the deep top. The low slab lies inside it, so
     * {@link DeckField#ofLayer} draws the deck from the mid group only.
     */
    public float midBaseY, midTopY, midCover;
    /** High slab (cirrus and cirrostratus). */
    public float highBaseY, highTopY, highCover;
    /** Top of the fog layer. Equal to the ground when there is no fog. */
    public float fogTopY;
    /** One deep deck from the low base to the mid top, under steady rain (2.6.1); the deck is held in the mid slab. */
    public boolean nimbostratus;
    /** Enough local precipitation to establish a bank before the first visible streaks. */
    public static final float BANK_INTENSITY = .01f;
    /** A snowy column can support a growing deck without contributing liquid rain or scud. */
    public boolean snowing;

    /** Fills every field with the no-cloud value over {@code groundY}. */
    public LayerStack clear(double groundY) {
        float gy = (float) ground(groundY);
        lowType = NONE;
        lowBaseY = gy;
        lowTopY = gy;
        lowCover = 0;
        midBaseY = gy;
        midTopY = gy;
        midCover = 0;
        highBaseY = gy;
        highTopY = gy;
        highCover = 0;
        fogTopY = gy;
        nimbostratus = false;
        snowing = false;
        return this;
    }

    /**
     * Fills this stack from one {@link CloudGeometry#layers} call (ATMOSPHERE-DESIGN 2.6 and 2.6.1).
     *
     * @param g the holder that call filled
     * @param groundY the ground the call was given (sanitised the same way)
     * @param lcl the lifting condensation level the call was given, in blocks; it decides STRATUS against STRATOCUMULUS
     * @param fog the fog strength the call was given (0 to 1)
     * @param cloudSt, cloudCu, cloudMid, cloudHigh the four covers the call was given
     *
     * <p>The low type follows the rule of 2.6: FOG when the fog layer is on; otherwise, when stratus or stratocumulus is
     * on and its cover is at least the cumulus cover, STRATUS below an LCL of 30 blocks and STRATOCUMULUS above it;
     * otherwise CUMULUS. Stratus and cumulus present together share one low slab that spans both. Covers are clamped to
     * [0, 1].
     */
    public LayerStack fromGeometry(CloudGeometry.Layers g, double groundY, double lcl, double fog, double cloudSt,
                                   double cloudCu, double cloudMid, double cloudHigh) {
        float gy = (float) ground(groundY);
        if (g.fogOn) {
            lowType = FOG;
            lowBaseY = (float) g.fogBaseY;
            lowTopY = (float) g.fogTopY;
            lowCover = (float) AtmosMath.clamp(fog, 0, 1);
        } else if (g.stratusOn || g.cumulusOn) {
            double base = Double.POSITIVE_INFINITY;
            double top = Double.NEGATIVE_INFINITY;
            if (g.stratusOn) {
                base = Math.min(base, g.stratusBaseY);
                top = Math.max(top, g.stratusTopY);
            }
            if (g.cumulusOn) {
                base = Math.min(base, g.cumulusBaseY);
                top = Math.max(top, g.cumulusTopY);
            }
            lowBaseY = (float) base;
            lowTopY = (float) top;
            boolean layered = g.stratusOn && AtmosMath.clamp(cloudSt, 0, 1) >= AtmosMath.clamp(cloudCu, 0, 1);
            if (layered) {
                lowType = lcl < AtmosMicrophysics.STRATUS_LCL ? STRATUS : STRATOCUMULUS;
            } else {
                lowType = CUMULUS;
            }
            double sc = g.stratusOn ? AtmosMath.clamp(cloudSt, 0, 1) : 0;
            double cc = g.cumulusOn ? AtmosMath.clamp(cloudCu, 0, 1) : 0;
            lowCover = (float) Math.max(sc, cc);
        } else {
            lowType = NONE;
            lowBaseY = gy;
            lowTopY = gy;
            lowCover = 0;
        }
        fogTopY = g.fogOn ? (float) g.fogTopY : gy;
        midBaseY = g.midOn ? (float) g.midBaseY : gy;
        midTopY = g.midOn ? (float) g.midTopY : gy;
        midCover = g.midOn ? (float) AtmosMath.clamp(cloudMid, 0, 1) : 0;
        highBaseY = g.highOn ? (float) g.highBaseY : gy;
        highTopY = g.highOn ? (float) g.highTopY : gy;
        highCover = g.highOn ? (float) AtmosMath.clamp(cloudHigh, 0, 1) : 0;
        nimbostratus = g.midNimbo;
        snowing = false;
        return this;
    }

    /** A finite ground inside the planet's Y range; a NaN ground is sea level, as in {@link CloudGeometry}. */
    private static double ground(double groundY) {
        if (Double.isNaN(groundY)) {
            return CloudGeometry.SEA_Y;
        }
        return AtmosMath.clamp(groundY, CloudGeometry.MIN_Y, CloudGeometry.TOP_Y);
    }
}
