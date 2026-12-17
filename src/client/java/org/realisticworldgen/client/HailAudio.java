package org.realisticworldgen.client;

/** The sound of hail with no game types in it, so the counts, the material mapping and the pitch ranges can be checked
 *  outside the game. {@link LocalHail} asks it how many stones land this tick, what each one lands on, and how loud and
 *  high each impact is, and then plays the vanilla sound that {@link Sound} names. */
final class HailAudio {
    /** Most impacts in one tick, whatever the storm: the limiter that keeps a hailstorm from becoming a wall of clatter. */
    static final int MAX_PER_TICK=6;
    /** Hail never makes a louder impact than this, in the ground case, before the intensity is applied. */
    static final double GROUND_LOUDEST=.30,GROUND_QUIETEST=.10;
    /** A roof is struck nearer to the player, so its hits are louder than a ground hit at full storm. */
    static final double ROOF_QUIETEST=.25,ROOF_LOUDEST=.45;
    /** Water takes a stone with a small, fixed splash. */
    static final float WATER_VOLUME=.04F,WATER_PITCH=1.8F;
    /** Roof hits per tick: one to three. */
    static final int ROOF_MIN=1,ROOF_MAX=3;

    /** What a stone of hail lands on, as far as its sound goes. */
    enum Surface {STONE,METAL,ICE,GLASS,WOOD,LEAVES,SNOW,SOFT,WATER}
    /** The vanilla impact each surface makes, named here so the mapping is testable and the client resolves it. */
    enum Sound {GLASS_HIT,WOOD_HIT,AZALEA_LEAVES_HIT,SNOW_HIT,SOFT_HIT,SPLASH}
    record Hit(Sound sound,float volume,float pitch) {}

    private HailAudio() {}

    /** Impacts this tick: {@code round(intensity · (1 + diameter / 15) · 2)}, never negative, never more than
     *  {@link #MAX_PER_TICK}. A non-finite input is silence rather than a thrown range error. */
    static int count(double intensity,double diameterMm) {
        if(!Double.isFinite(intensity)||!Double.isFinite(diameterMm))return 0;
        double i=Math.clamp(intensity,0,1),d=Math.clamp(diameterMm,0,60);
        long n=Math.round(i*(1+d/15)*2);
        return (int)Math.clamp(n,0,MAX_PER_TICK);
    }

    /** Which vanilla impact a surface makes. Stone, metal, ice and glass all ring with the glass sound; soft ground
     *  (grass, gravel, sand, mud, powder snow) thuds with its own sound and does not ring like glass. */
    static Sound sound(Surface surface) {
        return switch(surface) {
            case STONE,METAL,ICE,GLASS -> Sound.GLASS_HIT;
            case WOOD -> Sound.WOOD_HIT;
            case LEAVES -> Sound.AZALEA_LEAVES_HIT;
            case SNOW -> Sound.SNOW_HIT;
            case SOFT -> Sound.SOFT_HIT;
            case WATER -> Sound.SPLASH;
        };
    }

    /** One ground impact. {@code unit} is a random number in [0,1). Loudness scales with intensity and is always within
     *  {@link #GROUND_QUIETEST} to {@link #GROUND_LOUDEST}; water is always the same small splash. */
    static Hit ground(Surface surface,double intensity,double unit) {
        double u=Math.clamp(unit,0,1),i=Double.isFinite(intensity)?Math.clamp(intensity,0,1):0;
        if(surface==Surface.WATER)return new Hit(Sound.SPLASH,WATER_VOLUME,WATER_PITCH);
        float volume=(float)((GROUND_QUIETEST+(GROUND_LOUDEST-GROUND_QUIETEST)*u)*i);
        return new Hit(sound(surface),volume,pitch(surface,u));
    }

    /** One roof impact at {@link #ROOF_QUIETEST} to {@link #ROOF_LOUDEST}. Water cannot be a roof. */
    static Hit roof(Surface surface,double unit) {
        double u=Math.clamp(unit,0,1);
        if(surface==Surface.WATER)return new Hit(Sound.SPLASH,WATER_VOLUME,WATER_PITCH);
        return new Hit(sound(surface),(float)(ROOF_QUIETEST+(ROOF_LOUDEST-ROOF_QUIETEST)*u),pitch(surface,u));
    }

    /** How far above the player's head, in blocks, a roof may be and still ring over them. A house roof is a few blocks up;
     *  a cave ceiling is the surface far above, and is silent. */
    static final int ROOF_REACH=8;

    /** Whether the first blocking block over the player's column is a roof over them: it stands above the player's head,
     *  within {@link #ROOF_REACH}. {@code feetY} is the block the player stands in, and {@code roofY} the block the stones
     *  would strike. Leaves count as roof, because they block motion. */
    static boolean roofInReach(int feetY,int roofY) {
        long gap=(long)roofY-(feetY+1L);
        return gap>=0&&gap<=ROOF_REACH;
    }

    /** Roof impacts this tick, one to three, from a random number in [0,1). */
    static int roofHits(double unit) {
        double u=Math.clamp(unit,0,1);
        return Math.min(ROOF_MAX,ROOF_MIN+(int)(u*(ROOF_MAX-ROOF_MIN+1)));
    }

    /** Hard surfaces ring high, wood a little lower, and leaves, snow and soft ground thud near the middle of the range. */
    static float pitch(Surface surface,double unit) {
        double u=Math.clamp(unit,0,1);
        double pitch=switch(surface) {
            case STONE,METAL,ICE,GLASS -> 1.6+.4*u;
            case WOOD -> 1.4+.4*u;
            case LEAVES,SNOW,SOFT -> 1.0+.2*u;
            case WATER -> WATER_PITCH;
        };
        return (float)pitch;
    }
}
