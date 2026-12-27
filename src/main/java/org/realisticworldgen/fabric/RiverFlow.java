package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.RiverFlowLaw;
import org.realisticworldgen.planet.RiverFlowSample;

/**
 * The public river-flow API (design 3.1.6). Signatures are frozen when RL-6 merges.
 *
 * <p><b>Thread safety:</b> every method is safe on any thread. Server reads go through the immutable model cache and the
 * per-level flow scale; client reads go through the installed immutable view of {@link RiverCurrentRuntime}.</p>
 *
 * <p><b>Both-sides contract:</b> the same call works on the server and on the client and yields the same answer from
 * the same quantized field. The server path reads {@link RiverFlowField} (RL-15b); until RL-23 replaces the client
 * internals, the client delegates to {@link RiverCurrentRuntime}: on the client the velocity (the server's live speed, packet
 * {@code river_currents_v2}) and the rapid byte are known, so a client sample has {@code scaleKey} -1, {@code scale} 1,
 * {@code baseSpeed == speed}, the column's rapid class and intensity and zero lateral.</p>
 */
public final class RiverFlow {
    private RiverFlow() {}

    /**
     * How many cells above a column's received water range still belong to the river (surface cell +1, step lip +2: counted on a
     * saved world, 17 flowing cells at +2, none higher). ONE lip for everything: the client draws a river class on a cell up to
     * maxY + LIP ({@code RiverWaterLook.LIP}) and the push ({@link RiverEntityCurrent#isRiverVoxel}, {@link #sample}) moves a body in
     * the same cells, so a cell that looks like it flows also carries what is in it (RW-F3).
     */
    public static final int LIP = 2;

    /** Live sample for a water voxel in a river column (y in [minY, maxY+LIP], source or flowing), else null. Any thread, both sides. */
    public static RiverFlowSample sample(BlockGetter level,int x,int y,int z) {
        RiverFlowSample s=sampleColumn(level,x,z);
        return s!=null&&y>=s.minY()&&y<=s.maxY()+LIP?s:null;
    }

    /** Same, ignoring y (surface particles, leaves, duckweed). */
    public static RiverFlowSample sampleColumn(BlockGetter level,int x,int z) {
        if(level instanceof ServerLevel server) {
            if(StandingWater.contains(server,x,z))return null; // a beaver pond over the channel: still water (3.3.4)
            // The server reads the same quantized field a client receives (RL-15b). A chunk the worker has not prepared yet
            // answers "no river" for a few ms, which is vanilla behaviour.
            RiverFlowChunk chunk=RiverFlowField.chunk(server,x>>4,z>>4);
            if(chunk==null)return null;
            int local=((z&15)<<4)|(x&15);
            if(!chunk.present(local))return null;
            return chunk.sample(local,SurfaceRiverFlowService.currentScale(server,chunk.scaleKey(local)));
        }
        int[] range=RiverCurrentRuntime.clientColumnRange(level,x,z);
        if(range==null)return null;
        int y=range[0];
        Vec3 v=RiverCurrentRuntime.velocity(level,new BlockPos(x,y,z));
        return v==null?null:clientSample(v,RiverCurrentRuntime.clientRapidByte(level,x,z),range[0],range[1]);
    }

    /** Also used when all three pieces are already available from a single immutable client column. */
    public static RiverFlowSample clientSample(Vec3 v,int rapidByte,int minY,int maxY) {
        double speed=Math.hypot(v.x,v.z);
        if(!(speed>0)||!Double.isFinite(speed))return null;
        return make(-1L,v.x/speed,v.z/speed,speed,1,speed,(rapidByte>>6)-1,(rapidByte&63)/63f,minY,maxY);
    }

    /** Physical water velocity in b/t (no game-rule strength), null outside river water. */
    public static Vec3 velocity(BlockGetter level,BlockPos pos) {
        if(level instanceof ServerLevel) {
            RiverFlowSample s=sample(level,pos.getX(),pos.getY(),pos.getZ());
            return s==null?null:new Vec3(s.dirX()*(double)s.speed(),0,s.dirZ()*(double)s.speed());
        }
        return RiverCurrentRuntime.velocity(level,pos);
    }

    /** Rules on this side (server: game rules; client: the last river_flow_rules_v1). Scales the push only, 0 to 3. */
    public static double strength(Level level) {return RiverFlowRules.strength(level);}

    /** Danger rule on this side (server: game rule; client: the last river_flow_rules_v1). */
    public static boolean danger(Level level) {return RiverFlowRules.danger(level);}

    private static RiverFlowSample make(long scaleKey,double dx,double dz,double base,double scale,double speed,
                                        int rapidClass,float rapid,int minY,int maxY) {
        int cls=RiverFlowLaw.SpeedClass.of(speed).ordinal();
        return new RiverFlowSample(scaleKey,(float)dx,(float)dz,(float)base,(float)scale,(float)speed,cls,
                rapidClass,rapid,0f,minY,maxY);
    }
}
