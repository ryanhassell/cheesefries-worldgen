package org.realisticworldgen.client;

import net.minecraft.client.renderer.fog.FogData;
import org.realisticworldgen.planet.WeatherEventState;

/** Severe-sand visibility composed as optical density, rather than as linear draw distance. The sky's obscurity, the
 *  fog and the sandstorm roar all read one strength from here, so the sound, the sky and the fog cannot drift apart. */
final class SandstormFogPolicy {
    record Range(float start, float end) {}
    /** Metres a second at which a sandstorm's wind reads as full. */
    static final double FULL_WIND_METRES=25;

    private SandstormFogPolicy() {}

    /** A sandstorm's strength, 0 to 1: its intensity, times how hard its wind blows up to {@link #FULL_WIND_METRES}. */
    static double strength(WeatherEventState event) {
        if(event==null||event.kind()!=WeatherEventState.Kind.SANDSTORM)return 0;
        return Math.clamp(event.intensity(),0,1)*Math.clamp(event.windMetresPerSecond()/FULL_WIND_METRES,0,1);
    }

    /** The reading the sky, the fog and the roar ALL take: the stronger of the commanded event over the player and the strength the wall latched
     *  when it rolled (the event drifts off the player long before the wall arrives, and the wall must keep its fog), times how much of the fog the
     *  camera has at the wall's distance. */
    static double driven(WeatherEventState event, double wallStrength, double fogShare) {
        double s = Math.max(strength(event), Math.clamp(wallStrength, 0, 1));
        return s * Math.clamp(fogShare, 0, 1);
    }

    static Range range(double strength) {
        double s = Math.clamp(strength, 0, 1);
        return new Range((float) (2 - 1.5 * s), (float) (16 - 8 * s));
    }

    static void apply(FogData fog, double strength) {
        double s = Math.clamp(strength, 0, 1);
        Range target = range(s);
        fog.environmentalStart = compose(fog.environmentalStart, target.start(), s);
        fog.environmentalEnd = compose(fog.environmentalEnd, target.end(), s);
        fog.skyEnd = Math.min(fog.skyEnd, fog.environmentalEnd);
        fog.cloudEnd = Math.min(fog.cloudEnd, fog.environmentalEnd);
        // The air is full of sand, so the fog is the sand's colour: warm tan, not the sky's blue-grey.
        tint(fog, s);
    }

    /** Pull the fog colour toward the sand tan by {@link DustWallLook#fogMix}. Alpha is untouched. */
    static void tint(FogData fog, double strength) {
        float by = DustWallLook.fogMix(strength);
        float[] c = DustWallLook.FOG_TAN;
        fog.color.set(fog.color.x() + (c[0] - fog.color.x()) * by, fog.color.y() + (c[1] - fog.color.y()) * by,
                fog.color.z() + (c[2] - fog.color.z()) * by, fog.color.w());
    }

    /** Blending inverse distance makes partial sand add extinction consistently at any render distance. */
    static float compose(float existing, float target, double strength) {
        double s = Math.clamp(strength, 0, 1);
        if (s == 0 || !Float.isFinite(existing) || existing <= target) return existing;
        return (float) (1 / ((1 - s) / existing + s / target));
    }
}
