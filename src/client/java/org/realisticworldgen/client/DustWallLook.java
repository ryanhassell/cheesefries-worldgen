package org.realisticworldgen.client;

/** The shape rules of a haboob's dust wall, kept apart from the renderer so they can be tested without a client.
 *
 *  A real haboob is not a box. Its face is a ragged rolling front: dense at the ground, thinning with height until the top is
 *  torn wisps, thinning again toward both ends, and tinted by the sand it lifted (warm tan or rust, never grey-blue). The wall is
 *  drawn as a few long noise-cut curtains ({@link DustWallGeometry}); these functions are the numbers behind its density and colour,
 *  and behind the fog that closes as it arrives. */
final class DustWallLook {
    /** Wall length along its front, nominal height, and depth behind the face, in blocks. */
    static final double WIDTH=420,HEIGHT=72,DEPTH=75;
    /** How far upwind of the player a new wall stands, so it can be watched from far off as it rolls in. */
    static final double START=700;
    /** The warm tan every wall is pulled toward whatever the ground under it is. */
    static final float[] TAN={.84F,.68F,.46F};

    private DustWallLook() {}

    /** How much of the wall's mass sits at a height, 0 at the top and 1 at the ground; {@code up} is 0 to 1. */
    static double heightDensity(double up) {
        double u=Math.clamp(up,0,1);
        return Math.pow(1-u,1.35);
    }

    /** How much of the wall's mass sits at a place along its front: full in the middle, ragged and thin toward the ends.
     *  {@code across} is the signed place along the front as a fraction of half the width, -1 to 1. */
    static double edgeDensity(double across) {
        double a=Math.min(1,Math.abs(across));
        if(a<.7) return 1;
        double t=(a-.7)/.3;
        return 1-t*t*(3-2*t);
    }

    /** A sand colour (0 to 1 per channel) pulled toward the warm tan. Never blue-grey: red stays at least a fifth over blue. */
    static float[] tint(float r,float g,float b) {
        float[] out=new float[3];
        float mix=.55F;
        out[0]=r*(1-mix)+TAN[0]*mix;
        out[1]=g*(1-mix)+TAN[1]*mix;
        out[2]=b*(1-mix)+TAN[2]*mix;
        out[2]=Math.min(out[2],out[1]*.85F);
        out[0]=Math.max(out[0],out[1]*1.05F);
        for(int i=0;i<3;i++) out[i]=Math.clamp(out[i],0,1);
        return out;
    }

    /** The fog colour a sandstorm pulls the air toward, mixed in at {@code strength} (0 to 1) up to {@link #FOG_MIX}. */
    static final float[] FOG_TAN={.78F,.62F,.42F};
    static final float FOG_MIX=.82F;
    /** How much of a sandstorm's fog the camera has at a given wall distance (blocks the front is upwind of the camera; negative once it
     *  has passed; NaN when no wall is tracked, which keeps the whole fog). The air is clear until the wall is a hundred and sixty blocks off,
     *  so a wall can be SEEN coming, and closes to the full storm fog as it arrives. */
    static double fogShare(double wallDistance) {
        if(Double.isNaN(wallDistance)) return 1;
        double t=Math.clamp(1-wallDistance/160,0,1);
        return t*t*(3-2*t);
    }
    /** How far the wall's front stands upwind of the player along the wind direction (dx,dz, a unit vector): positive while the wall is
     *  still coming, zero as it reaches the player, negative once it has passed. */
    static double wallDistance(double playerX,double playerZ,double frontX,double frontZ,double dx,double dz) {
        return (playerX-frontX)*dx+(playerZ-frontZ)*dz;
    }
    static float fogMix(double strength) {return (float)(FOG_MIX*Math.clamp(strength,0,1));}
}
