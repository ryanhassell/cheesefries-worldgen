package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

/** Shared current seam. Server physics reads the model; clients read an installed immutable packet view. */
public final class RiverCurrentRuntime {
    @FunctionalInterface public interface ClientLookup {Vec3 velocity(BlockGetter level,BlockPos pos);
        /** The column's real {minY,maxY} water range, or null when unknown. */
        default int[] columnRange(BlockGetter level,int x,int z) {return null;}
        /** The column's rapid byte (class+1 in the top 2 bits, 0..63 intensity; 0 = no rapid), 0 when unknown. */
        default int rapidByte(BlockGetter level,int x,int z) {return 0;}}
    private static volatile ClientLookup client=(level,pos)->null;
    private RiverCurrentRuntime() {}

    public static void installClient(ClientLookup lookup) {client=lookup==null?(level,pos)->null:lookup;}

    /** Client-side column water range {minY,maxY}, or null (server levels and unknown columns). */
    public static int[] clientColumnRange(BlockGetter level,int x,int z) {return level instanceof ServerLevel?null:client.columnRange(level,x,z);}

    /** Client-side rapid byte of a column (see {@link ClientLookup#rapidByte}), 0 on server levels and unknown columns. */
    public static int clientRapidByte(BlockGetter level,int x,int z) {return level instanceof ServerLevel?0:client.rapidByte(level,x,z);}

    /** Returns the authored water velocity (server: one-line delegate to {@link RiverFlow}, RL-15b), or null outside river water. */
    public static Vec3 velocity(BlockGetter level,BlockPos pos) {
        // RiverFlow.sampleColumn answers null for a beaver pond's columns (StandingWater, RL-14b), so ponds stay still water.
        if(level instanceof ServerLevel)return RiverFlow.velocity(level,pos);
        return client.velocity(level,pos);
    }

    /**
     * Returns an authored unit direction, or null to preserve vanilla's complete flow calculation. The vanilla
     * entity-current accumulator uses this vector as a direction; calibrated movement reads {@link #velocity}.
     */
    public static Vec3 flow(BlockGetter level,BlockPos pos) {
        Vec3 velocity=velocity(level,pos);
        if(velocity==null)return null;
        double length=Math.hypot(velocity.x,velocity.z);
        return length>0&&Double.isFinite(length)?new Vec3(velocity.x/length,0,velocity.z/length):null;
    }

    /** Pure selection used by the FlowingFluid hook: ordinary/flowing water keeps vanilla's exact vector. */
    public static Vec3 selectFlow(FluidState state,Vec3 vanilla,Vec3 authored) {
        if(state==null||vanilla==null)throw new IllegalArgumentException("missing fluid flow state");
        return state.getType()==net.minecraft.world.level.material.Fluids.WATER&&state.isSource()&&authored!=null
                ?authored:vanilla;
    }
}
