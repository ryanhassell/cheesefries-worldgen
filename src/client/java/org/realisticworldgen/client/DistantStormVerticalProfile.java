package org.realisticworldgen.client;

/** Pure bounded geometry for a distant storm deck and precipitation shaft. Inputs are client-visible proxies. */
final class DistantStormVerticalProfile {
    static final double MAX_WIND=.075;
    record Inputs(int anchorGround,int maxY,double strength,double rain,double snow,double seasonalTemperature,
                  int terrainLift,double wind,DistantStormAtmosphere.Cue cue) {
        Inputs {if(maxY<=anchorGround||!finite(strength,rain,snow,seasonalTemperature,wind)||terrainLift<0||wind<0||cue==null)throw new IllegalArgumentException("invalid distant storm profile inputs");}
    }
    record Profile(double cloudBase,double cloudTop,double shaftBottom,double driftBlocks) {
        Profile {if(!finite(cloudBase,cloudTop,shaftBottom,driftBlocks)||cloudTop<cloudBase||cloudBase<shaftBottom||driftBlocks<0)throw new IllegalArgumentException("invalid distant storm profile");}
        double height(int columnGround,double fraction,boolean cloud) {double f=Math.clamp(fraction,0,1),ground=columnGround+1;if(cloud)return Math.min(cloudTop,Math.max(ground+8,cloudBase+(cloudTop-cloudBase)*f));double bottom=Math.max(ground+2,shaftBottom);return bottom+(cloudBase-bottom)*f;}
        double fallDrift(double y,boolean cloud) {if(cloud||cloudBase<=shaftBottom)return 0;return driftBlocks*Math.clamp((cloudBase-y)/(cloudBase-shaftBottom),0,1);}
    }
    private DistantStormVerticalProfile() {}
    static Profile profile(Inputs in) {
        double strength=Math.clamp(in.strength,0,1),warm=Math.clamp((in.seasonalTemperature+.2)/1.6,0,1),lift=Math.clamp(in.terrainLift/32d,0,1),cap=in.maxY-3;
        // Packet precipitation is the only moisture evidence, so it lowers the deck modestly; this is not an LCL.
        double base=Math.min(cap,Math.max(in.anchorGround+28,in.anchorGround+58-14*strength-10*lift));
        double snowShare=in.snow/Math.max(1e-9,in.rain+in.snow);
        double depth=12+24*strength+10*warm-5*snowShare+8*lift;
        double top=Math.min(cap,base+Math.max(8,depth)),ground=in.anchorGround+1;
        double bottom=in.cue==DistantStormAtmosphere.Cue.VIRGA?ground+(base-ground)*.40:ground+2;
        double drift=Math.min(22,18*Math.clamp(in.wind/MAX_WIND,0,1)*(in.cue==DistantStormAtmosphere.Cue.VIRGA?.65:1));
        return new Profile(base,top,Math.min(base,bottom),drift);
    }
    static double seasonalTemperature(double biomeTemperature,double season) {if(!finite(biomeTemperature,season))throw new IllegalArgumentException("invalid seasonal temperature");return biomeTemperature+.25*Math.sin(2*Math.PI*season);}
    private static boolean finite(double... values){for(double value:values)if(!Double.isFinite(value))return false;return true;}
}
