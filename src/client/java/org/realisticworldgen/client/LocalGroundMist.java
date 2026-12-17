package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import org.realisticworldgen.planet.GroundMist;
import org.realisticworldgen.planet.LowFogVolume;

/** Bounded client sampler for low radiation mist. No particles, chunk loads, or climate claims live here. */
final class LocalGroundMist {
    private LocalGroundMist() {}
    private static final int SAMPLE_TICKS=20,RADIUS=12;
    private static double wetness,hollow,aboveGround,centerX,centerZ,saturation=1;
    private static final double[] grounds=new double[LowFogVolume.SAMPLES];
    private static int floor;
    private static double displacementX,displacementZ;
    private static long advectedAt=Long.MIN_VALUE;
    private static GroundMist.Field field=new GroundMist.Field(0,0,0,11,72);
    private static LowFogVolume.Field volume;
    private static long sampledAt=Long.MIN_VALUE;
    private static Object lastLevel;

    static double tick(Air.State s) {
        if(lastLevel!=s.level) {forget();lastLevel=s.level;}
        // LocalWeatherView has already replaced these with the server's coherent local sample when it is fresh.
        wetness=GroundMist.wetness(wetness,s.rain,s.snow);
        var surface=LocalWeatherView.surfaceWetness(s.level);
        if(surface!=null)wetness=Math.max(wetness,surface.fraction());
        displacementX=GroundMist.advect(displacementX,s.windX,advectedAt,s.time);
        displacementZ=GroundMist.advect(displacementZ,s.windZ,advectedAt,s.time);
        advectedAt=s.time;
        if(GroundMist.surveyDue(sampledAt,s.time,SAMPLE_TICKS)) {sampledAt=s.time;sampleTerrain(s);}
        aboveGround=Math.max(0,s.y-(floor+1));
        if(!s.skyOpen||s.underwater||s.underground||s.rain>.12F||s.snow>.12F||AtmosphereFacade.active(s.level)) {
            // P2-6: in atmosphere authority the live sample's fog layer (AtmosphereSky) is the one ground-fog input.
            volume=null;field=new GroundMist.Field(0,0,0,11,72);return 0;
        }
        double seasonalTemperature=s.temperature+.18*Math.sin(2*Math.PI*s.season);
        // The atmosphere's own fog layer (above) is the one fog input on a planet level; here, off a planet, nothing is held.
        saturation=LowFogMoistureHandoff.step(saturation,null);
        double fogWetness=GroundMist.atmosphereWetness(wetness,saturation);
        volume=new LowFogVolume.Field(centerX,centerZ,RADIUS,grounds,fogWetness,seasonalTemperature,s.night,
                s.windX,s.windZ,displacementX,displacementZ);
        double density=LowFogVolume.meanCameraDensity(volume,s.x,s.y,s.z);
        double end=72-58*density,start=2.2+8.8*(1-density);
        field=new GroundMist.Field(density,density,0,start,Math.max(start+8,end));
        return field.density();
    }

    private static void sampleTerrain(Air.State s) {
        int x=s.player.getBlockX(),z=s.player.getBlockZ();centerX=x;centerZ=z;
        floor=s.top(x,z);int sum=0,count=0,index=0;
        var pos=new BlockPos.MutableBlockPos();
        for(int dz=-RADIUS;dz<=RADIUS;dz+=RADIUS) for(int dx=-RADIUS;dx<=RADIUS;dx+=RADIUS) {
            pos.set(x+dx,floor,z+dz);
            // hasChunkAt is a read-only loaded-chunk fence: fog must never pull country in from disk/network.
            boolean loaded=s.level.hasChunkAt(pos);int sampled=loaded?s.top(x+dx,z+dz):floor;grounds[index++]=sampled;
            if((dx|dz)!=0&&loaded){sum+=sampled;count++;}
        }
        hollow=count==0?0:Math.clamp(sum/(double)count-floor,-8,16);
    }

    static double fogStart() {return field.start();}
    static double fogEnd() {return field.end();}
    static double density(double x,double y,double z){return volume==null?0:LowFogVolume.density(volume,x,y,z);}

    static void forget() {wetness=0;hollow=0;aboveGround=99;floor=0;centerX=centerZ=0;saturation=1;java.util.Arrays.fill(grounds,0);displacementX=displacementZ=0;
        advectedAt=sampledAt=Long.MIN_VALUE;lastLevel=null;
        volume=null;field=new GroundMist.Field(0,0,0,11,72);}
}
