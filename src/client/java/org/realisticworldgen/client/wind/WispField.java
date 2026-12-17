package org.realisticworldgen.client.wind;

import org.realisticworldgen.planet.Noise;

/** The wind at a point: the client's eased, gust-scaled wind vector plus a coherent world-space turbulence field
 *  (value noise advected with the wind, so neighbouring wisps flow alike and distant ones differ) and a small lift. */
public final class WispField {
    private final long seed;
    private double frameX,frameZ;

    public WispField(long seed) {this.seed=seed;}

    /** Moves the turbulence pattern one tick downwind. */
    public void advance(double windX,double windZ) {frameX+=windX;frameZ+=windZ;}

    /** The visual head speed in blocks per tick for a real wind of v blocks per tick: (2.5 + 140 v) blocks per second. */
    public static double visualSpeed(double v) {
        double ramp=Math.clamp(v/WispTuning.TINY_SPEED,0,1);
        return (WispTuning.SPEED_BASE*ramp+WispTuning.SPEED_GAIN*Math.max(0,v))/WispTuning.TICKS_PER_SECOND;
    }

    /** Length of the visible trail in blocks. */
    public static double trailBlocks(double v) {return WispTuning.TRAIL_BASE+WispTuning.TRAIL_GAIN*Math.max(0,v);}

    /** How many recorded ticks the trail shows: its length in blocks over the head's speed per tick, between 8 and 44. */
    public static int trailWindow(double v,double speedScale) {
        double per=visualSpeed(v)*speedScale;
        if(!(per>1e-9))return WispTuning.TRAIL_TICKS;
        return (int)Math.clamp(Math.round(trailBlocks(v)/per),WispTuning.WINDOW_MIN,WispTuning.TRAIL_TICKS);
    }

    /** 0 to 1: how turbulent the air is at a point (used to decide how many curls a wisp gets). */
    public double turbulence(double x,double y,double z,long tick) {
        double c=WispTuning.CORRELATION,t=tick/WispTuning.DRIFT_TIME;
        return Math.abs(Noise.value(seed^0x51L,(x-frameX)/c,y/c+t,(z-frameZ)/c));
    }

    /** Writes the air velocity at (x,y,z) in blocks per tick: out = {x,y,z}. */
    public void velocity(double windX,double windZ,double x,double y,double z,long tick,double[] out) {
        double c=WispTuning.CORRELATION,t=tick/WispTuning.DRIFT_TIME;
        double fx=(x-frameX)/c,fz=(z-frameZ)/c,fy=y/c+t;
        double speed=Math.hypot(windX,windZ);
        out[0]=windX+WispTuning.TURBULENCE*speed*Noise.value(seed^0x11L,fx,fy,fz);
        out[2]=windZ+WispTuning.TURBULENCE*speed*Noise.value(seed^0x22L,fx,fy,fz);
        out[1]=WispTuning.LIFT*speed*Noise.value(seed^0x33L,fx,fy,fz);
    }
}
