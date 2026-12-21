package org.realisticworldgen.client;

/** What the sandstorm's dust wall tells the rest of the client: the renderer ({@link DustWallRenderer}), the fog and the fixture. */
public final class SandLook {
    /** Where the wall's front stands, written once a client tick by {@code WindAir}: the front's centre now and a tick ago (so a frame can
     *  interpolate and the wall never lurches), the unit direction it travels, the ground it last stood on, and the sand tint. */
    public record Wall(double prevX, double prevZ, double x, double z, double dx, double dz, double ground, double strength, float r, float g, float b) {}

    /** How far the wall's front stands from the player along the wind, in blocks: positive while it is still upwind, negative once it
     *  has passed, NaN with no wall. */
    public static volatile double wallDistance=Double.NaN;
    private static volatile Wall wall;
    private static volatile double exposure=1;
    static void exposure(double value) {exposure=value;}

    /** The tracked wall, or null. */
    static Wall wall() {return wall;}
    static void set(Wall w,double distance) {wall=w;wallDistance=distance;}
    static void clear() {wall=null;wallDistance=Double.NaN;exposure=1;}
    /** The share of a sandstorm's fog the camera has right now, tied to the wall (the whole fog while no wall is tracked). */
    static double fogShare() {return exposure*DustWallLook.fogShare(wallDistance);}
    /** The tracked wall's own sandstorm strength, 0 to 1, latched while the commanded event was over the player (0 with no wall). */
    static double wallStrength() {var w=wall;return w==null?0:Math.clamp(w.strength(),0,1);}
    /** One line of what the last frame drew (for the fixture's notes). */
    public static String debugLine() {return DustWallRenderer.debugLine();}
    private SandLook() {}
}
