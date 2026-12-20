package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import org.realisticworldgen.planet.GroundMist;
import org.realisticworldgen.planet.LowFogVolume;

/** Bounded client sampler for low radiation mist. No particles, chunk loads, or climate claims live here. */
final class LocalGroundMist {
    private LocalGroundMist() {}
    private static final int SAMPLE_TICKS=20,RADIUS=12;
    private static double wetness,centerX,centerZ;
    private static final double[] grounds=new double[LowFogVolume.SAMPLES];
    private static double displacementX,displacementZ;
    private static long advectedAt=Long.MIN_VALUE;
    private static long sampledAt=Long.MIN_VALUE;
    private static Object lastLevel;

    static double tick(Air.State s) {
        if(lastLevel!=s.level) {forget();lastLevel=s.level;}
        // AtmosphereSky owns the planet's fog. Do not sample fallback terrain there.
        if(AtmosphereFacade.active(s.level))return 0;
        // LocalWeatherView has already replaced these with the server's coherent local sample when it is fresh.
        wetness=GroundMist.wetness(wetness,s.rain,s.snow);
        var surface=LocalWeatherView.surfaceWetness(s.level);
        if(surface!=null)wetness=Math.max(wetness,surface.fraction());
        displacementX=GroundMist.advect(displacementX,s.windX,advectedAt,s.time);
        displacementZ=GroundMist.advect(displacementZ,s.windZ,advectedAt,s.time);
        advectedAt=s.time;
        if(GroundMist.surveyDue(sampledAt,s.time,SAMPLE_TICKS)) {sampledAt=s.time;sampleTerrain(s);}
        if(!s.skyOpen||s.underwater||s.underground||s.rain>.12F||s.snow>.12F)return 0;
        double seasonalTemperature=s.temperature+.18*Math.sin(2*Math.PI*s.season);
        var volume=new LowFogVolume.Field(centerX,centerZ,RADIUS,grounds,wetness,seasonalTemperature,s.night,
                s.windX,s.windZ,displacementX,displacementZ);
        return LowFogVolume.meanCameraDensity(volume,s.x,s.y,s.z);
    }

    private static void sampleTerrain(Air.State s) {
        int x=s.player.getBlockX(),z=s.player.getBlockZ();centerX=x;centerZ=z;
        int floor=s.top(x,z),index=0;
        var pos=new BlockPos.MutableBlockPos();
        for(int dz=-RADIUS;dz<=RADIUS;dz+=RADIUS) for(int dx=-RADIUS;dx<=RADIUS;dx+=RADIUS) {
            pos.set(x+dx,floor,z+dz);
            // hasChunkAt is a read-only loaded-chunk fence: fog must never pull country in from disk/network.
            grounds[index++]=(dx|dz)!=0&&s.level.hasChunkAt(pos)?s.top(x+dx,z+dz):floor;
        }
    }

    static void forget() {wetness=0;centerX=centerZ=0;java.util.Arrays.fill(grounds,0);displacementX=displacementZ=0;
        advectedAt=sampledAt=Long.MIN_VALUE;lastLevel=null;}
}
