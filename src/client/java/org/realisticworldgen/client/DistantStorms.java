package org.realisticworldgen.client;

import net.minecraft.server.level.ParticleStatus;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biomes;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.fabric.AtmosphereContent;

import java.util.ArrayList;
import java.util.HashMap;

/** Sparse distant curtains from the server's coherent neighborhood; never a screen overlay or weather authority. */
final class DistantStorms implements AirEffect {
    private record Context(DistantStormAtmosphere.Cue cue,double temperature,int terrainLift,double wind) {}
    private final ArrayList<DistantStormLayout.Cue> cues=new ArrayList<>();
    private DistantStormWind.Direction drift;private net.minecraft.client.multiplayer.ClientLevel driftLevel;private long driftTrack=Long.MIN_VALUE;
    @Override public String name(){return "distant coherent storms";}
    @Override public double cap(){return 18;}
    @Override public double want(Air.State air) {
        cues.clear();
        if(air.particles==ParticleStatus.MINIMAL||air.underwater) {
            drift=null;driftLevel=null;return 0;
        }
        long track=DistantStormView.trackEpoch(air);
        if(driftLevel!=air.level||driftTrack!=track){drift=null;driftLevel=air.level;driftTrack=track;}
        cues.addAll(DistantStormView.cues(air));
        if(cues.isEmpty()){drift=null;return 0;}
        drift=DistantStormWind.step(drift,air.windX,air.windZ);
        double sum=0;for(var cue:cues)sum+=cue.strength();return Math.min(cap(),2.4*sum)*DistantStormVisibility.cloudShare(air.rain);
    }
    @Override public void emit(Air.State air,double share) {
        if(cues.isEmpty())return;
        int count=Air.count(air,share);
        if(count==0)return;
        // Keep curtain indices intact while skipping hidden cloud geometry and terrain reads.
        boolean hideClouds=air.cloudsOff||CloudStyleRouter.owns();
        var contexts=new HashMap<DistantStormLayout.Cue,Context>();
        var anchorGrounds=new HashMap<DistantStormLayout.Cue,Integer>();
        var profiles=new HashMap<DistantStormLayout.Cue,DistantStormVerticalProfile.Profile>();
        var footprint=DistantStormLayout.footprint(cues,count,air.time);double windSpeed=Math.hypot(air.windX,air.windZ),driftX=drift.x()*windSpeed,driftZ=drift.z()*windSpeed;
        var cloudCounts=new HashMap<DistantStormLayout.Cue,Integer>();
        var cloudIndices=new HashMap<DistantStormLayout.Cue,Integer>();
        var curtainCounts=new HashMap<DistantStormLayout.Cue,Integer>();
        var curtainIndices=new HashMap<DistantStormLayout.Cue,Integer>();
        var phases=new HashMap<DistantStormLayout.Cue,DistantStormLifecycle.Phase>();
        DistantStormTerrainSight.ColumnTop horizon=(x,z)->loaded(air,x,z)?air.top(x,z):DistantStormTerrainSight.UNKNOWN;
        for(var point:footprint)if(point.cloud())cloudCounts.merge(point.cue(),1,Integer::sum);else curtainCounts.merge(point.cue(),1,Integer::sum);
        for(var point:footprint) {
            if(point.cloud()&&hideClouds)continue;
            var cue=point.cue();double x=point.x(),z=point.z(),heightFraction=point.heightFraction();
            int cloudLayer=0,precipitationIndex=-1;var phase=phases.computeIfAbsent(cue,c->DistantStormLifecycle.phase(c.x()-air.x,c.z()-air.z,c.motionX(),c.motionZ()));
            if(point.cloud()){int cloudIndex=cloudIndices.merge(cue,1,Integer::sum)-1;var cloud=DistantStormCloudGeometry.sample(cloudIndex,cloudCounts.get(cue),cue.strength(),air.time,driftX,driftZ,phase.anvilScale());x=cue.x()+cloud.dx();z=cue.z()+cloud.dz();heightFraction=cloud.heightFraction();double anchorDistance=Math.hypot(cue.x()-air.x,cue.z()-air.z);cloudLayer=StormCloudAppearance.depthLayer(Math.hypot(x-air.x,z-air.z)-anchorDistance,55);}
            else {int curtainIndex=curtainIndices.merge(cue,1,Integer::sum)-1;precipitationIndex=curtainIndex;var curtain=DistantStormCurtainGeometry.sample(curtainIndex,curtainCounts.get(cue),cue.strength(),air.time,driftX,driftZ,phase.curtainScale());x=cue.x()+curtain.dx();z=cue.z()+curtain.dz();}
            int bx=(int)Math.floor(x),bz=(int)Math.floor(z);if(!loaded(air,bx,bz))continue;
            var context=contexts.computeIfAbsent(cue,c->context(air,c));boolean cloud=point.cloud()||context.cue()==DistantStormAtmosphere.Cue.TERRAIN_CLOUD&&heightFraction>.7;
            if(cloud&&hideClouds)continue;
            int ground=air.top(bx,bz),initialGround=ground;
            int anchor=anchorGrounds.computeIfAbsent(cue,c->{int cx=(int)Math.floor(c.x()),cz=(int)Math.floor(c.z());
                return loaded(air,cx,cz)?air.top(cx,cz):initialGround;});
            var profile=profiles.computeIfAbsent(cue,c->DistantStormVerticalProfile.profile(new DistantStormVerticalProfile.Inputs(anchor,
                    air.level.getMaxY(),c.strength(),c.rain(),c.snow(),DistantStormVerticalProfile.seasonalTemperature(context.temperature(),air.season),context.terrainLift(),context.wind(),context.cue())));
            double y=profile.height(ground,heightFraction,cloud),fallDrift=profile.fallDrift(y,cloud);
            if(fallDrift>0){x+=drift.x()*fallDrift;z+=drift.z()*fallDrift;bx=(int)Math.floor(x);bz=(int)Math.floor(z);if(!loaded(air,bx,bz))continue;ground=air.top(bx,bz);y=profile.height(ground,heightFraction,false);}
            if(y<=ground+1)continue;
            if(!DistantStormTerrainSight.visible(air.x,air.y,air.z,x,y,z,horizon))continue;
            if(!Air.inSight(air,x,y,z))continue;
            double choose=air.random.nextDouble()*(cue.rain()+cue.snow());
            if(cloud){Air.draw(air,AtmosphereContent.STORM_CLOUD,x,y,z,driftX*3,StormCloudAppearance.encode(heightFraction,cloudLayer,cue.strength()),driftZ*3);}
            else if(choose<cue.rain()){if(DistantStormCurtainStyle.visible(precipitationIndex,air.time,cue.rain()))Air.draw(air,AtmosphereContent.RAIN_STREAK,x,y,z,driftX*8,DistantStormCurtainStyle.fallSpeed(cue.rain(),air.random.nextDouble()),driftZ*8);}
            else Air.draw(air,ParticleTypes.SNOWFLAKE,x,y,z,driftX*2,-.05-air.random.nextDouble()*.04,driftZ*2);
        }
    }
    private static Context context(Air.State air,DistantStormLayout.Cue cue){
        int x=(int)Math.floor(cue.x()),z=(int)Math.floor(cue.z());double wind=Math.hypot(air.windX,air.windZ);
        int step=32,ux=wind>1e-9?(int)Math.round(air.windX/wind*step):0,uz=wind>1e-9?(int)Math.round(air.windZ/wind*step):0;
        if(!loaded(air,x,z)||!loaded(air,x-ux,z-uz)||!loaded(air,x+ux,z+uz))return new Context(DistantStormAtmosphere.Cue.CURTAIN,air.temperature,0,wind);
        var pos=air.scratch.set(x,air.top(x,z),z);var biome=air.level.getBiome(pos);boolean dry=biome.is(Biomes.DESERT)||biome.is(BiomeTags.IS_BADLANDS)
                ||biome.is(Biomes.SAVANNA)||biome.is(Biomes.SAVANNA_PLATEAU)||biome.is(Biomes.WINDSWEPT_SAVANNA)
                ||biome.is(org.realisticworldgen.fabric.AtacamaContent.HYPERARID_DESERT_BIOME);
        var evidence=new DistantStormAtmosphere.Evidence(dry,biome.value().getBaseTemperature(),air.top(x-ux,z-uz),air.top(x,z),air.top(x+ux,z+uz),wind);
        return new Context(DistantStormAtmosphere.classify(cue,evidence),evidence.temperature(),Math.max(0,evidence.centerTop()-evidence.upwindTop()),wind);
    }
    private static boolean loaded(Air.State air,int x,int z){return air.level.getChunkSource().hasChunk(x>>4,z>>4);}
}
