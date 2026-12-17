package org.realisticworldgen.client;

/** R368. Where the game's own clouds are, as arithmetic, kept where it can be checked.
 *
 *  Minecraft's clouds are a texture laid over the world a pixel to a twelve-block cell, four blocks thick, drifting
 *  toward -X at three hundredths of a block a tick off the world's own game clock, with the texture tiling every
 *  {@code width} cells. The renderer never says where a cell is in world space: it works relative to the camera, wraps the
 *  drift, and draws the cells round the camera shifted by the fraction left over. Every one of those steps was read out
 *  of 26.3's {@code CloudRenderer.prepare} and {@code tryBuildCell}, and they collapse to the two lines below -- which
 *  {@code AtmosphereCheckMain} holds against a line-for-line re-run of the renderer's own camera-relative arithmetic, at
 *  many cameras and many times, so a break in the cloud the mod shines light through is a break the player can see.
 *
 *  The clock is {@code ClientLevel.getGameTime()}: the level extractor hands exactly that to the renderer. */
public final class AirCloud {
    private AirCloud() {}
    /** Blocks across a cell, blocks thick, blocks a tick of drift, and the renderer's fixed offset along Z. */
    public static final double CELL=12,THICK=4,DRIFT=.030000001f,OFFSET_Z=3.96;
    /** Ticks of drift per texture cell of wrap: the renderer wraps its clock at {@code width*400}. */
    public static final long WRAP=400;

    /** How far the cloud layer has drifted toward -X, in blocks, as the renderer counts it: a clock wrapped once the
     *  texture has come all the way round. */
    public static double drift(long gameTime,float partial,int width) {
        float t=(float)Math.floorMod(gameTime,(long)width*WRAP)+partial;
        return t*(float)DRIFT;
    }
    /** The texture column over world X at a moment. */
    public static int column(double x,long gameTime,float partial,int width) {
        return Math.floorMod(cellX(x,drift(gameTime,partial,width)),width);
    }
    /** The unwrapped cell number over world X, for a drift already worked out: neighbouring cells differ by one. */
    public static int cellX(double x,double drift) {return (int)Math.floor((x+drift)/CELL);}
    /** The unwrapped cell number over world Z. */
    public static int cellZ(double z) {return (int)Math.floor((z+OFFSET_Z)/CELL);}
    /** The world X and Z of the middle of an unwrapped cell. */
    public static double middleX(int cell,double drift) {return (cell+.5)*CELL-drift;}
    public static double middleZ(int cell) {return (cell+.5)*CELL-OFFSET_Z;}
    /** The texture row over world Z. The clouds do not drift along Z. */
    public static int row(double z,int height) {return Math.floorMod(cellZ(z),height);}

    /** How far along a direction from an eye the underside of the cloud layer is, or -1 where the direction never meets it
     *  (level or downward) or the eye is not under it. */
    public static double toBase(double eyeY,double base,double dy) {
        if(!(dy>1e-6)||eyeY>=base) return -1;
        return (base-eyeY)/dy;
    }
}
