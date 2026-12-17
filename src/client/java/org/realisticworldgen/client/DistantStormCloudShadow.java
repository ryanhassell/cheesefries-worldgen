package org.realisticworldgen.client;

import java.util.List;

/** Pure player-local shadow cast by the bounded coherent storm cues. This changes no world or block light. */
final class DistantStormCloudShadow {
    static final double CLOUD_HEIGHT=86,MIN_SUN=.14,MAX_THROW=320;
    private DistantStormCloudShadow() {}

    static double coverage(List<DistantStormLayout.Cue> cues,double x,double z,double sunX,double sunY,double sunZ) {
        return coverage(cues,x,z,sunX,sunY,sunZ,CLOUD_HEIGHT);
    }
    static double coverage(List<DistantStormLayout.Cue> cues,double x,double z,double sunX,double sunY,double sunZ,double cloudHeight) {
        if(cues==null||cues.isEmpty()||!finite(x,z,sunX,sunY,sunZ)||sunY<=MIN_SUN)return 0;
        double height=Math.clamp(cloudHeight,28,180),scale=Math.min(MAX_THROW/height,1/sunY),strongest=0;
        for(var cue:cues) {
            double strength=Math.clamp(cue.strength(),0,1);
            if(strength<.38)continue;
            // The cue is the cloud column. Project opposite the sunlight onto the ground, capped near the horizon.
            double cx=cue.x()-sunX*height*scale,cz=cue.z()-sunZ*height*scale;
            double motion=Math.hypot(cue.motionX(),cue.motionZ()),ux=motion>1e-6?cue.motionX()/motion:1,uz=motion>1e-6?cue.motionZ()/motion:0;
            double dx=x-cx,dz=z-cz,along=dx*ux+dz*uz,across=-dx*uz+dz*ux;
            // Strong/deep packet cells own broader, darker footprints; coherent motion stretches the cloud track.
            double acrossRadius=28+27*strength,alongRadius=acrossRadius*(motion>1e-6?1.45:1.15);
            double inside=1-along*along/(alongRadius*alongRadius)-across*across/(acrossRadius*acrossRadius);
            if(inside<=0)continue;
            double edge=smooth(inside/.42),thickness=smooth((strength-.38)/.62);
            strongest=Math.max(strongest,edge*thickness*(.34+.36*strength));
        }
        return Math.clamp(strongest,0,.70);
    }
    /** Eases visible shadow toward vanilla's dimming as modeled local rain reaches the observer, but keeps at least 65%
     *  of the shadow under heavy rain instead of letting it fall to zero. */
    static double localShare(double localRain){return 1-.35*smooth((localRain-.08)/.62);}
    /** Representative cloud-to-receiver height from a bounded base/top profile approximation. */
    static double height(double cloudBase,double cloudTop,double receiverGround){if(!finite(cloudBase,cloudTop,receiverGround)||cloudTop<cloudBase)return CLOUD_HEIGHT;return Math.clamp((cloudBase+cloudTop)*.5-receiverGround,28,180);}
    private static double smooth(double v){double t=Math.clamp(v,0,1);return t*t*(3-2*t);}
    private static boolean finite(double... values){for(double value:values)if(!Double.isFinite(value))return false;return true;}
}
