package org.realisticworldgen.client;

import net.minecraft.client.renderer.fog.FogData;

/** The frame's final fog, as the voxel cloud renderer needs it. WeatherFogMixin records it once per frame after
 *  AirSky has had its say; the cloud boxes then haze toward the fog colour by horizontal distance, and disappear into
 *  it in a whiteout, sandstorm or sea-fog bank. Render thread only. */
public final class CloudFog {
    /** Vanilla's cloud fade end is replaced by this when the frame carries none. */
    /** The haze end when no fog is captured: 3,840 blocks, four times the retired renderer's 960-block reach (CR25 kept the value). */
    static final double FALLBACK_END = 3840;
    /** Below this environmental end, the air is opaque enough that clouds fully vanish into the fog. */
    static final double WHITEOUT_END = 48;
    /** Above WHITEOUT_END the whiteout eases out over this band, so a thickening or clearing storm never snaps a deck. */
    static final double WHITEOUT_RAMP_END = 2 * WHITEOUT_END;
    private static boolean captured;
    private static int color = 0xFFFFFF;
    private static double cloudEnd = FALLBACK_END;
    private static double environmentalEnd = Double.POSITIVE_INFINITY;

    private CloudFog() {}

    /** Stores this frame's fog; a null or non-finite field falls back to a clear sky. */
    public static void capture(FogData fog) {
        if (fog == null || fog.color == null) { captured = false; return; }
        color = channel(fog.color.x) << 16 | channel(fog.color.y) << 8 | channel(fog.color.z);
        cloudEnd = Float.isFinite(fog.cloudEnd) && fog.cloudEnd > 0 ? fog.cloudEnd : FALLBACK_END;
        environmentalEnd = Float.isFinite(fog.environmentalEnd) ? fog.environmentalEnd : Double.POSITIVE_INFINITY;
        captured = true;
    }

    /** This frame's fog colour as 0xRRGGBB, or white before the first capture (the cloud renderer's haze colour). */
    public static int color() {return captured ? color : 0xFFFFFF;}

    /** This frame's environmental fog end in blocks, or +infinity when none was captured (no whiteout). */
    public static double environmentalEnd() {return captured ? environmentalEnd : Double.POSITIVE_INFINITY;}

    /** The captured fog applied to one shaded RGB value at a horizontal distance in blocks. */
    static int apply(int rgb, double distance) {
        return captured ? mix(rgb, color, distance, cloudEnd, environmentalEnd) : rgb;
    }

    /** Pure. Distance haze runs from 30% of {@code end} (untouched) to {@code end} (90% fog colour). The whiteout
     *  (environmental end at or under 48 blocks, easing out to 96) gives the full fog colour at every distance; the
     *  larger of the two weights applies, so the overhead deck never jumps when the air crosses the edge. */
    static int mix(int rgb, int fogRgb, double distance, double end, double environmentalEnd) {
        double env = Double.isNaN(environmentalEnd) ? Double.POSITIVE_INFINITY : environmentalEnd;
        double whiteout = 1 - smooth(WHITEOUT_END, WHITEOUT_RAMP_END, env);
        double e = Double.isFinite(end) && end > 0 ? end : FALLBACK_END;
        double haze = Double.isNaN(distance) ? 0 : .9 * smooth(.30 * e, e, distance);
        double weight = Math.max(haze, whiteout);
        if (!(weight > 0)) return rgb;
        int out = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            double from = rgb >>> shift & 255, to = fogRgb >>> shift & 255;
            out |= (int) Math.round(from + (to - from) * weight) << shift;
        }
        return out;
    }

    private static double smooth(double a, double b, double value) {
        double t = Math.clamp((value - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static int channel(float unit) {
        return (int) Math.round(Math.clamp(unit, 0F, 1F) * 255);
    }
}
