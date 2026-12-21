package org.realisticworldgen.client;

import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;

/** Wind-blown rain streaks from the server's sampled precipitation. The rain sound is vanilla's, played from the local rain. */
final class LocalRain implements AirEffect {
    @Override public String name(){return "local rain";}
    @Override public double cap(){return 28;}
    @Override public double want(Air.State s) {
        return streaks(s,AtmospherePrecipitation.live(s.level));
    }

    static double streaks(Air.State s,AtmospherePrecipitation.Forms forms) {
        // Air can already be at the destination while the published shower is still at departure.
        if(!AtmosphereView.localPrecipitation(s))return 0;
        // Virga hangs aloft independently of the liquid reaching the camera.
        if((forms==null||!forms.virgaMode())&&!AtmosphereView.rainVisible(s.level))return 0;
        if(forms!=null)return atmosphereWant(s,forms);
        return !s.localWeather||s.underwater||s.rain<.04?0:24*s.rain;
    }

    /** P2-7. Virga streaks need no ground rain; drizzle is denser; a camera above the cloud base sees no rain at its level. */
    private static double atmosphereWant(Air.State s,AtmospherePrecipitation.Forms forms) {
        if(!s.localWeather||s.underwater)return 0;
        double strength=forms.virgaMode()?forms.virga():s.rain;
        if(strength<.04)return 0;
        if(Double.isFinite(forms.ceilingY())&&s.y>=forms.ceilingY())return 0;
        return 24*strength*forms.densityScale();
    }

    @Override public void emit(Air.State s,double share) {
        var forms=AtmospherePrecipitation.live(s.level);
        if(forms!=null) {emitAtmosphere(s,share,forms);return;}
        int count=Air.count(s,share);
        for(int i=0;i<count;i++) {
            double x=s.x+(s.random.nextDouble()-.5)*28,z=s.z+(s.random.nextDouble()-.5)*28;
            double y=s.y+5+s.random.nextDouble()*18;
            int bx=Mth.floor(x),bz=Mth.floor(z);
            boolean loaded=PrecipitationPass.loadedColumn(s.level,bx,bz);
            int firstOpen=loaded?org.realisticworldgen.fabric.Heights.free(
                s.level,Heightmap.Types.MOTION_BLOCKING,bx,bz):Integer.MAX_VALUE;
            if(!candidateVisible(loaded,firstOpen,y))continue;
            if(!Air.inSight(s,x,y,z))continue;
            var drift=LocalPrecipitationWind.rain(s.windX,s.windZ);
            draw(s,x,y,z,drift.x(),LocalPrecipitationWind.rainFall(s.random.nextDouble()),drift.z(),
                1,Double.NEGATIVE_INFINITY);
        }
    }

    /** The atmosphere's rain: leans with the sample wind (60 degree cap), drizzle shorter and slower, virga only below the base. */
    private static void emitAtmosphere(Air.State s,double share,AtmospherePrecipitation.Forms forms) {
        int count=Air.count(s,share);
        boolean virga=forms.virgaMode();
        double floor=forms.virgaFloorY();
        for(int i=0;i<count;i++) {
            double x=s.x+(s.random.nextDouble()-.5)*28,z=s.z+(s.random.nextDouble()-.5)*28;
            double y=AtmospherePrecipitation.spawnY(s.y,forms.ceilingY(),floor,virga,s.random.nextDouble());
            if(Double.isNaN(y))continue;
            int bx=Mth.floor(x),bz=Mth.floor(z);
            boolean loaded=PrecipitationPass.loadedColumn(s.level,bx,bz);
            int firstOpen=loaded?org.realisticworldgen.fabric.Heights.free(
                s.level,Heightmap.Types.MOTION_BLOCKING,bx,bz):Integer.MAX_VALUE;
            if(!candidateVisible(loaded,firstOpen,y))continue;
            if(!Air.inSight(s,x,y,z))continue;
            double fall=LocalPrecipitationWind.rainFall(s.random.nextDouble())*forms.fallScale();
            var drift=AtmospherePrecipitation.lean(s.windX,s.windZ,fall);
            draw(s,x,y,z,drift.x(),fall,drift.z(),(float)forms.lengthScale(),floor);
        }
    }

    private static void draw(Air.State s,double x,double y,double z,double dx,double dy,double dz,float scale,double floor) {
        RainStreakParticle.local(scale,floor);
        try {Air.draw(s,AtmosphereContent.RAIN_STREAK,x,y,z,dx,dy,dz);}
        finally {RainStreakParticle.local(1,Double.NaN);}
    }

    /** A neighboring opening can show rain while the observer stands under a roof. */
    static boolean candidateVisible(boolean loaded,int firstOpenY,double spawnY) {
        return loaded&&Double.isFinite(spawnY)&&spawnY>=firstOpenY;
    }

    /** No looped voice any more: vanilla's own rain sound now plays from the local rain at real splash points and under
     *  roofs (LocalPrecipitationEffectsMixin), and a second loop on top of it would double the storm. {@link LocalRainVoice}
     *  and {@link #audioTarget} are kept for the later ambient layers. */
    @Override public void voice(Air.State s) {}

    static float audioTarget(boolean localWeather,float localRain,boolean skyOpen,boolean underwater) {
        if(!localWeather||localRain<.04F||!skyOpen||underwater)return 0;
        return Math.clamp(.035F+.105F*localRain,0,.14F);
    }
}
