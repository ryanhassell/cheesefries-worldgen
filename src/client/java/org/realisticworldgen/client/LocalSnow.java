package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.WeatherEventState;

import java.util.ArrayList;
import java.util.List;

/** Local model snowfall independent of vanilla's dimension-wide weather. The server packet supplies only intensity;
 * flakes are a bounded client visual and never change blocks, climate state, or the conserved water budget. */
final class LocalSnow implements AirEffect {
    static final int BLIZZARD_LIFETIME=30,MAX_TRACKED_BLIZZARD_FLAKES=768;
    record Spawn(double x,double y,double z,double dx,double dy,double dz) {}
    private record Tracked(Particle particle,double sway,double fallUnit,int startStep) {}
    private final List<Tracked> tracked=new ArrayList<>();
    private ClientLevel trackedLevel;
    private int motionStep;

    private static boolean frozen(Air.State s) {
        return s.level!=null&&!s.level.tickRateManager().runsNormally();
    }

    void track(Particle particle,long key) {
        tracked.add(new Tracked(particle,(unit(mix(key+3))-.5)*.10,unit(mix(key+4)),motionStep));
    }

    @Override public String name(){return "local snow";}
    @Override public double cap(){return 24;}
    @Override public double want(Air.State s) {
        if(!visible(s.localWeather,s.snow,s.underwater)||frozen(s)||!AtmosphereView.localPrecipitation(s)||aboveCloudBase(s))return 0;
        return (blizzard(s)?24:20)*s.snow;
    }
    /** P2-7. A camera at or above the cloud base of a snowing deck sees no flakes at its level (atmosphere authority only). */
    private static boolean aboveCloudBase(Air.State s) {
        var forms=AtmospherePrecipitation.live(s.level);
        return forms!=null&&Double.isFinite(forms.ceilingY())&&s.y>=forms.ceilingY();
    }
    @Override public void voice(Air.State s) {
        if(trackedLevel!=s.level) {tracked.clear();trackedLevel=s.level;}
        if(tracked.isEmpty()||frozen(s))return;
        // A reload or full particle group can discard a flake without ever ticking or removing it.
        // Keep wind through the admission tick and full lifetime, even after the storm ends.
        // Count advancing callbacks so clock corrections cannot age out a visible flake.
        motionStep++;
        for(var iterator=tracked.iterator();iterator.hasNext();) {
            var flake=iterator.next();
            if(!flake.particle().isAlive()||motionStep-flake.startStep()>BLIZZARD_LIFETIME+1) {iterator.remove();continue;}
            var motion=LocalPrecipitationWind.blizzardMotion(s.windX,s.windZ,flake.sway(),flake.fallUnit());
            flake.particle().setParticleSpeed(motion.x(),motion.y(),motion.z());
        }
    }
    @Override public void emit(Air.State s,double share) {
        int count=Air.count(s,share);
        boolean blizzard=blizzard(s);
        if(count==0)return;
        var forms=AtmospherePrecipitation.live(s.level);
        double ceiling=forms==null?Double.NaN:forms.ceilingY();
        for(int i=0;i<count;i++) {
            Spawn flake=sample(s.time,i,s.x,s.y,s.z,s.windX,s.windZ,blizzard,ceiling);
            if(Double.isFinite(ceiling)&&flake.y>=ceiling)continue;
            int blockX=Mth.floor(flake.x),blockZ=Mth.floor(flake.z);
            boolean loaded=PrecipitationPass.loadedColumn(s.level,blockX,blockZ);
            int openY=loaded?org.realisticworldgen.fabric.Heights.free(s.level,Heightmap.Types.MOTION_BLOCKING,blockX,blockZ):Integer.MAX_VALUE;
            if(!candidateVisible(loaded,openY,flake.y))continue;
            // Upwind flakes can start behind the camera and cross its view a moment later. Keep those incoming
            // trajectories when facing downwind; native particle collision still stops them at roofs and walls.
            if(!Air.inSight(s,flake.x,flake.y,flake.z)&&(!blizzard||!Air.inSight(s,
                    flake.x+flake.dx*BLIZZARD_LIFETIME*.5,flake.y+flake.dy*BLIZZARD_LIFETIME*.5,
                    flake.z+flake.dz*BLIZZARD_LIFETIME*.5)))continue;
            if(!blizzard) {
                Air.draw(s,ParticleTypes.SNOWFLAKE,flake.x,flake.y,flake.z,flake.dx,flake.dy,flake.dz);
                continue;
            }
            if(tracked.size()>=MAX_TRACKED_BLIZZARD_FLAKES||!allowed(s.particles,seed(s.time,i,s.x,s.z)))continue;
            Particle particle=Minecraft.getInstance().particleEngine.createParticle(
                    ParticleTypes.SNOWFLAKE,flake.x,flake.y,flake.z,flake.dx,flake.dy,flake.dz);
            if(particle!=null) {
                particle.setLifetime(BLIZZARD_LIFETIME);
                particle.setParticleSpeed(flake.dx,flake.dy,flake.dz);
                track(particle,seed(s.time,i,s.x,s.z));
            }
        }
    }

    static boolean visible(boolean localWeather,float snow,boolean underwater) {
        return localWeather&&snow>=AtmosphereWeatherAdapter.FLAKE_MIN&&!underwater;
    }
    static boolean candidateVisible(boolean loaded,int firstOpenY,double spawnY) {
        return loaded&&Double.isFinite(spawnY)&&spawnY>=firstOpenY;
    }
    /** Matches the direct-particle setting gate already used by local hail. */
    static boolean allowed(ParticleStatus status,long key) {
        return status==ParticleStatus.ALL||(status==ParticleStatus.DECREASED&&Math.floorMod(key,3)!=0);
    }

    private static boolean blizzard(Air.State state) {
        WeatherEventState event=LocalWeatherView.events(state.level);
        return BlizzardFogPolicy.strength(event)>0;
    }

    /** Stable world-time layout. Each tick/index pair maps to one flake in a 28×14×28 box above the player. */
    static Spawn sample(long tick,int index,double x,double y,double z,double windX,double windZ) {
        return sample(tick,index,x,y,z,windX,windZ,false);
    }
    /** Blizzard flakes start mostly upwind, so their much faster motion sweeps through the visible volume. */
    static Spawn sample(long tick,int index,double x,double y,double z,double windX,double windZ,boolean blizzard) {
        return sample(tick,index,x,y,z,windX,windZ,blizzard,Double.NaN);
    }
    static Spawn sample(long tick,int index,double x,double y,double z,double windX,double windZ,boolean blizzard,double ceiling) {
        long key=seed(tick,index,x,z);
        double first=unit(key),second=unit(mix(key+1));
        if(!blizzard) {
            // On a ridge the lowered cell base can exclude the entire normal 4..18 block band.
            // Lower its start to at most half the headroom. Keep the spread and clip at the base.
            double lift=Double.isFinite(ceiling)?Math.clamp((ceiling-y)*.5,0,4):4;
            double oy=lift+unit(mix(key+2))*14;
            double sway=(unit(mix(key+3))-.5)*.018;
            var drift=LocalPrecipitationWind.snow(windX,windZ,sway);
            return new Spawn(x+(first-.5)*28,y+oy,z+(second-.5)*28,
                    drift.x(),-.055-unit(mix(key+4))*.045,drift.z());
        }
        // Put the stream in the close white-fog volume and at eye level. At blizzard speed it then spends its visible
        // life crossing the player instead of decaying somewhere overhead or already downwind.
        double oy=-3+unit(mix(key+2))*12;
        double length=Math.hypot(windX,windZ),along=-20+first*12,cross=(second-.5)*20;
        double ux=length<1e-9?1:windX/length,uz=length<1e-9?0:windZ/length;
        double sway=(unit(mix(key+3))-.5)*.10;
        var motion=LocalPrecipitationWind.blizzardMotion(windX,windZ,sway,unit(mix(key+4)));
        return new Spawn(x+ux*along-uz*cross,y+oy,z+uz*along+ux*cross,
                motion.x(),motion.y(),motion.z());
    }
    private static long seed(long tick,int index,double x,double z) {
        return mix(tick*0x632be59bd9b4e019L^((long)Math.floor(x)*0x9e3779b97f4a7c15L)
                ^((long)Math.floor(z)*0xc2b2ae3d27d4eb4fL)^index*0x94d049bb133111ebL);
    }
    private static long mix(long x){x^=x>>>33;x*=0xff51afd7ed558ccdL;x^=x>>>33;x*=0xc4ceb9fe1a85ec53L;return x^(x>>>33);}
    private static double unit(long x){return (x>>>11)*0x1.0p-53;}
}
