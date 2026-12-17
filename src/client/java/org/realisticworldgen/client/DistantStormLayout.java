package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;

/** Pure projection from live distant cues to a bounded, smoothly moving footprint of particles. */
final class DistantStormLayout {
    /** Cues closer together than this are one anchor (about the old 128-block neighbourhood spacing, times 1.25). */
    private static final double ANCHOR_SEPARATION=128*1.25;
    /** {@code radius} is the live cell's core radius in blocks; {@code motion} is the direction of travel. */
    record Cue(double x,double z,double rain,double snow,double motionX,double motionZ,double radius){
        Cue(double x,double z,double rain,double snow,double motionX,double motionZ){this(x,z,rain,snow,motionX,motionZ,0);}
        Cue(double x,double z,double rain,double snow){this(x,z,rain,snow,0,0,0);}
        double strength(){return Math.max(rain,snow);}}
    record FootprintPoint(Cue cue,double x,double z,double heightFraction,boolean cloud) {}
    private DistantStormLayout() {}
    static List<Cue> anchors(List<Cue> cues){var anchors=new ArrayList<Cue>();
        for(var cue:cues){boolean separate=true;for(var anchor:anchors)if(Math.hypot(cue.x-anchor.x,cue.z-anchor.z)<ANCHOR_SEPARATION){separate=false;break;}
            if(separate)anchors.add(cue);if(anchors.size()==3)break;}
        return List.copyOf(anchors);
    }
    static List<FootprintPoint> footprint(List<Cue> cues,int count,long time){var anchors=anchors(cues);if(anchors.isEmpty()||count<=0)return List.of();
        var points=new ArrayList<FootprintPoint>(count);double phase=time*.012;
        for(int i=0;i<count;i++){var cue=anchors.get(i%anchors.size());int layer=i/anchors.size();boolean cloud=layer%3==0;int column=cloud?layer/3:(layer-layer/3-1)/2;
            double angle=phase+column*2.399963229728653;double radius=(cloud?24:14)+Math.sqrt(column+1)*(cloud?7:5);
            // Irrational-height sequence fills the shaft instead of stacking particles in two obvious flat bands.
            double vertical=(layer*.6180339887498949+.31)%1;
            points.add(new FootprintPoint(cue,cue.x+Math.cos(angle)*radius,cue.z+Math.sin(angle)*radius,vertical,cloud));}
        return List.copyOf(points);
    }
}
