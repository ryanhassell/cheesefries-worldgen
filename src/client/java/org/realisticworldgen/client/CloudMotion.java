package org.realisticworldgen.client;

/**
 * Continuous client-side phase for the fine voxel mask. Wind is expressed in blocks per game tick.
 */
final class CloudMotion {
    /** The largest cloud drift, with a rounding margin: 30 m/s (the wind field's ceiling) times 0.025 blocks per tick per m/s. */
    static final double MAX_SPEED=30*(.5/20)+1e-6;

    record Offset(double x,double z) {
        Offset {if(!Double.isFinite(x)||!Double.isFinite(z))throw new IllegalArgumentException("invalid cloud offset");}
    }
    /** Offset and velocity at one monotonic client tick. Re-anchoring changes velocity without changing position. */
    record Phase(long tick,double x,double z,double windX,double windZ) {
        Phase {
            if(tick<0||!Double.isFinite(x)||!Double.isFinite(z)||!validWind(windX,windZ))
                throw new IllegalArgumentException("invalid cloud motion phase");
        }
    }

    /**
     * The renderer's own continuous drift (R2): position plus the low-passed velocity at one tick. The velocity follows the
     * packet wind with {@link org.realisticworldgen.client.clouds.CloudSmoothing#DRIFT_TAU_TICKS}, so the position never
     * steps at a packet; it starts at the first packet's wind, so a constant wind gives exactly wind times time.
     */
    record Glide(long tick,double x,double z,double vx,double vz) {
        Glide {
            if(tick<0||!Double.isFinite(x)||!Double.isFinite(z)||!validWind(vx,vz))throw new IllegalArgumentException("invalid cloud glide");
        }
    }

    private CloudMotion() {}

    /** Advances a glide to {@code tick} under the target wind (exact for a constant target); a null or older glide starts fresh. */
    static Glide glide(Glide prev,long tick,double windX,double windZ) {
        if(prev==null||tick<prev.tick)return new Glide(tick,0,0,windX,windZ);
        double dt=tick-prev.tick;if(dt==0)return prev;
        double tau=org.realisticworldgen.client.clouds.CloudSmoothing.DRIFT_TAU_TICKS,k=Math.exp(-dt/tau),a=tau*(1-k);
        return new Glide(tick,prev.x+windX*dt+(prev.vx-windX)*a,prev.z+windZ*dt+(prev.vz-windZ)*a,windX+(prev.vx-windX)*k,windZ+(prev.vz-windZ)*k);
    }

    static Phase start(long tick,double windX,double windZ){return new Phase(tick,0,0,windX,windZ);}

    static Offset offset(Phase phase,long tick) {
        if(phase==null||tick<phase.tick)throw new IllegalArgumentException("cloud motion time moved backwards");
        double elapsed=tick-phase.tick;
        return new Offset(phase.x+phase.windX*elapsed,phase.z+phase.windZ*elapsed);
    }

    static Phase reanchor(Phase phase,long tick,double windX,double windZ) {
        var offset=offset(phase,tick);
        return new Phase(tick,offset.x,offset.z,windX,windZ);
    }

    /** World origin of a persistent cloud-space cell. Geometry uses this; the mask uses the integer cell coordinates. */
    static double worldOrigin(long cloudCell,int step,double offset) {
        if(step<=0||!Double.isFinite(offset))throw new IllegalArgumentException("invalid cloud lattice");
        double world=cloudCell*(double)step+offset;
        if(!Double.isFinite(world))throw new IllegalArgumentException("cloud lattice overflow");
        return world;
    }

    /** The same inverse transform for shadow and ray occupancy queries. */
    static double cloudCoordinate(double world,double offset) {
        double cloud=world-offset;
        if(!Double.isFinite(cloud))throw new IllegalArgumentException("invalid cloud query");
        return cloud;
    }

    static long cloudCell(double world,int step,double offset) {
        if(step<=0)throw new IllegalArgumentException("invalid cloud step");
        return (long)Math.floor(cloudCoordinate(world,offset)/step);
    }

    private static boolean validWind(double x,double z){return Double.isFinite(x)&&Double.isFinite(z)&&Math.hypot(x,z)<=MAX_SPEED;}
}
