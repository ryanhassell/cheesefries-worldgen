package org.realisticworldgen.client;
/** Pure intensity styling: weak cells leave broken shafts; strong cells lengthen and fill them. */
final class DistantStormCurtainStyle{private DistantStormCurtainStyle(){}static boolean visible(int index,long time,double intensity){double threshold=.18+.82*Math.clamp(intensity,0,1);return fraction(index*.6180339887498949+Math.floor(time/8d)*.137)<threshold;}static double fallSpeed(double intensity,double jitter){return -.28-.30*Math.clamp(intensity,0,1)-.08*Math.clamp(jitter,0,1);}private static double fraction(double v){return v-Math.floor(v);}}
