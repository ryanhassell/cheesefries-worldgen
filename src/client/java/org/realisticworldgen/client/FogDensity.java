package org.realisticworldgen.client;

import net.minecraft.client.renderer.fog.FogData;

/** The Fog Density slider's law. Every fog this mod adds to the air (the live atmosphere's visibility, cloud deck and
 *  fog layer, the storm light, sea fog, radiation mist, sandstorm and blizzard) works by pulling the distances the game
 *  already worked out INWARD. {@link AirSky#apply} snapshots the game's own fog before any of that happens and hands the
 *  snapshot and the pulled result here, so one rule covers every source and none can be forgotten.
 *
 *  THE LAW, for a density {@code d} (0 to 2, 1 = the mod as designed):
 *  the mod's fog end becomes {@code modEnd / d}, never further out than the game's own end and never nearer than the
 *  floor below. At 0 the mod contributes nothing and the game's own distance fog stands; at 1 the result is the mod's
 *  own number; at 2 every end is half as far. Starts move the same way. The fog colour is carried by the mod's tint
 *  scaled by {@code min(d, 1)}.
 *
 *  THE FLOOR. At density 1 the end is never nearer than {@link #CLEAR_MIN_END} blocks in clear air and
 *  {@link #CLOUD_MIN_END} blocks inside a cloud or a sandstorm/blizzard wall, blended by how much of the camera's air is
 *  one; above density 1 the floor shrinks by the density, but never below {@link #ABSOLUTE_MIN_END}. The floor only ever
 *  limits what the MOD took away: if the game's own end is nearer than the floor (rain fog, powder snow) that stands.
 *
 *  Pure arithmetic plus one FogData writer; vanilla water, lava, powder snow, blindness and darkness fog never reach it
 *  (see {@code AirSky.apply}). */
public final class FogDensity {
    private FogDensity() {}

    public static final double MIN_DENSITY = 0, MAX_DENSITY = 2, DEFAULT_DENSITY = 1;
    /** Nearest the mod's fog end may be at density 1, in clear air and inside a cloud or wall. */
    public static final float CLEAR_MIN_END = 24, CLOUD_MIN_END = 8, ABSOLUTE_MIN_END = 4;

    /** The game's own fog for the frame, before the mod touched it. */
    public record Snapshot(float start, float end, float skyEnd, float cloudEnd, float r, float g, float b) {
        public static Snapshot of(FogData fog) {
            return new Snapshot(fog.environmentalStart, fog.environmentalEnd, fog.skyEnd, fog.cloudEnd,
                    fog.color.x(), fog.color.y(), fog.color.z());
        }
    }

    /** A density clamped into 0..2; a NaN is the default. */
    public static double clamp(double density) {
        return density != density ? DEFAULT_DENSITY : Math.clamp(density, MIN_DENSITY, MAX_DENSITY);
    }

    /** The nearest fog end allowed: 24 in clear air down to 8 in a cloud (by {@code cloudShare} 0..1), shrinking above density 1. */
    public static float minEnd(double cloudShare, double density) {
        double share = cloudShare != cloudShare ? 0 : Math.clamp(cloudShare, 0, 1);
        double base = CLEAR_MIN_END + (CLOUD_MIN_END - CLEAR_MIN_END) * share;
        return (float) Math.max(ABSOLUTE_MIN_END, base / Math.max(1, clamp(density)));
    }

    /** One fog distance. {@code vanilla} is the game's, {@code mod} what the mod pulled it to, {@code floor} the nearest allowed. */
    public static float end(float vanilla, float mod, double density, float floor) {
        if (!(mod < vanilla)) return mod; // the mod did not thicken this one
        double d = clamp(density);
        if (d <= 0) return vanilla;
        double moved = Math.min(vanilla, mod / d);
        return (float) Math.max(moved, Math.min(vanilla, floor));
    }

    /** A fog start, moved by the same law without a floor. */
    public static float start(float vanilla, float mod, double density) {
        if (!(mod < vanilla)) return mod;
        double d = clamp(density);
        return d <= 0 ? vanilla : (float) Math.min(vanilla, mod / d);
    }

    /** Rewrites the frame's fog, already thickened by the mod, to the slider's density. {@code cloudShare} is 0 in clear air, 1 inside a cloud or a wall. */
    public static void scale(FogData fog, Snapshot vanilla, double density, double cloudShare) {
        double d = clamp(density);
        float floor = minEnd(cloudShare, d);
        float end = end(vanilla.end(), fog.environmentalEnd, d, floor);
        fog.environmentalEnd = end;
        fog.environmentalStart = Math.min(start(vanilla.start(), fog.environmentalStart, d), end);
        fog.skyEnd = end(vanilla.skyEnd(), fog.skyEnd, d, Math.min(end, floor));
        fog.cloudEnd = end(vanilla.cloudEnd(), fog.cloudEnd, d, Math.min(end, floor));
        float by = (float) Math.min(d, 1);
        fog.color.set(vanilla.r() + (fog.color.x() - vanilla.r()) * by, vanilla.g() + (fog.color.y() - vanilla.g()) * by,
                vanilla.b() + (fog.color.z() - vanilla.b()) * by, fog.color.w());
    }
}
