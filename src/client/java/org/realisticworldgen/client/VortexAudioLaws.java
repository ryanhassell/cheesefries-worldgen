package org.realisticworldgen.client;

import org.realisticworldgen.planet.atmosphere.VortexRec;
import org.realisticworldgen.planet.atmosphere.VortexView;

import java.util.List;

/** One directional funnel voice and one surrounding wind bed. Overlapping storms never stack their gains. */
final class VortexAudioLaws {
    static final double RANGE=25_000;
    double roar,howl,pitch,dx,dz,debris;

    static double offset(double d,double span) {
        return span>0?d-span*Math.rint(d/span):d;
    }

    static double roarGain(int kind,double distance,double speed) {
        boolean water=kind==VortexRec.KIND_WATERSPOUT;
        double scale=water?.4:kind==VortexRec.KIND_LANDSPOUT?.6:1;
        double falloff=1-Math.clamp(distance/(water?600:3000),0,1);
        return Math.min(1,.9*scale*Math.pow(falloff,1.6)*Math.max(0,speed)/60);
    }

    static double howlGain(double wind) {
        double t=Math.clamp((wind-25)/30,0,1);
        return .8*t*t*(3-2*t);
    }

    /** Use the same minimum image as the sampler, including for the stereo direction. */
    void mix(List<VortexView> views,double x,double z,double spanX,double spanZ,double wind,
             double health,boolean open,boolean underwater,boolean underground) {
        roar=howl=dx=dz=debris=0;
        pitch=1;
        if(underwater||underground||health<=0)return;
        double exposure=(open?1:.5)*health;
        for(VortexView v:views) {
            boolean cyclone=v.isCyclone();
            double ax=offset((cyclone?v.x:v.cx)-x,spanX);
            double az=offset((cyclone?v.z:v.cz)-z,spanZ);
            double d=Math.hypot(ax,az);
            double level=exposure*v.presence;
            if(cyclone) {
                // Restrict the wind sample to the cyclone's wind field, so unrelated mountain gusts stay quiet.
                double gale=v.r17>0?v.r17:4*v.radius;
                if(d<2.5*gale)howl=Math.max(howl,level*howlGain(wind));
                continue;
            }
            boolean water=v.kind==VortexRec.KIND_WATERSPOUT;
            double gain=level*v.funnelAlpha*roarGain(v.kind,d,v.vmax);
            if(!water&&d<150)debris=Math.max(debris,gain*(1-d/150));
            if(gain<=roar)continue;
            roar=gain;
            pitch=water?1.3:.85+.15*v.vmax/95;
            double pan=d>0?16/d:0;
            dx=ax*pan;
            dz=az*pan;
        }
    }
}
