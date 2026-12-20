package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import org.realisticworldgen.fabric.VolcanoQuakePayload;

/**
 * VOLCANOES-V2 2.5, card VO-12, the client half of a small earthquake: the camera shakes for a second or two when the server
 * sends a {@link VolcanoQuakePayload.Quake}. No mixin and no block: each client tick the view is turned by the CHANGE in a
 * decaying wobble, so the offsets sum to nothing and the view is back where the player left it when the shake ends (a player
 * who turns the mouse meanwhile keeps every turn). The size obeys the Screen Effects slider of the video settings (0 = still).
 *
 * <p>The wobble itself is {@link #yaw} and {@link #pitch}, pure functions of the shake's age, so they can be pinned offline.
 */
public final class QuakeShake {
    private QuakeShake() {}

    /** The turn in degrees, at full strength, at the peak of the wobble (yaw; pitch is a little less). */
    public static final double MAX_YAW = 1.1, MAX_PITCH = .7;

    /** The fade of a shake {@code age} ticks into one of {@code length} ticks: up over the first eighth, down to nothing at the
     *  end (squared, so the tail dies away gently). 0 outside [0, length]. */
    public static double envelope(double age, double length) {
        if(length <= 0 || age <= 0 || age >= length) return 0;
        double u = age / length;
        double in = Math.min(1, u * 8);
        double out = 1 - u;
        return in * out * out;
    }

    /** The yaw turn in degrees {@code age} ticks into a shake (two incommensurate wobbles, so no pattern repeats). */
    public static double yaw(double strength, double age, double length) {
        return strength * MAX_YAW * envelope(age, length) * (.7 * Math.sin(age * 2.31) + .3 * Math.sin(age * 4.07 + 1.3));
    }

    public static double pitch(double strength, double age, double length) {
        return strength * MAX_PITCH * envelope(age, length) * (.7 * Math.sin(age * 1.77 + .6) + .3 * Math.sin(age * 3.61 + 2.1));
    }

    // ---------------------------------------------------------------- the running shake

    private static double strength, length, age;
    private static double appliedYaw, appliedPitch;

    /** A quake arrived: it replaces a weaker one running and is ignored by a stronger one. */
    public static synchronized void start(VolcanoQuakePayload.Quake quake) {
        double left = Math.max(0, length - age) / Math.max(1, length) * strength;
        if(quake.strength() < left) return;
        strength = quake.strength();
        length = quake.ticks();
        age = 0;
    }

    public static synchronized boolean running() {return age < length;}

    /** One client tick: turns the view by the change in the wobble. {@code scale} is the Screen Effects setting (0 to 1). */
    static synchronized double[] step(double scale) {
        if(age >= length && appliedYaw == 0 && appliedPitch == 0) return new double[]{0, 0};
        age++;
        double ty = 0, tp = 0;
        if(age < length) {ty = yaw(strength * scale, age, length); tp = pitch(strength * scale, age, length);}
        double dy = ty - appliedYaw, dp = tp - appliedPitch;
        appliedYaw = ty;
        appliedPitch = tp;
        return new double[]{dy, dp};
    }

    /** Account only for the pitch the player could actually move through. Never
     *  repay a turn that was clipped at a pole or lost to float rounding. */
    static synchronized double[] step(double scale, float pitch) {
        double previous = appliedPitch;
        var delta = step(scale);
        if(delta[1] != 0) {
            float next = (float) Math.clamp(pitch + delta[1], -90, 90);
            delta[1] = (double) next - pitch;
            appliedPitch = age < length ? previous + delta[1] : 0;
        }
        return delta;
    }

    public static void tick(Minecraft client) {
        var player = client.player;
        if(player == null) {forget(); return;}
        if(client.isPaused()) return;
        double scale = client.options.screenEffectScale().get();
        float pitch = player.getXRot();
        double[] d = step(scale, pitch);
        if(d[0] == 0 && d[1] == 0) return;
        player.setYRot((float) (player.getYRot() + d[0]));
        player.setXRot((float) (pitch + d[1]));
    }

    public static synchronized void forget() {
        strength = 0;
        length = 0;
        age = 0;
        appliedYaw = 0;
        appliedPitch = 0;
    }
}
