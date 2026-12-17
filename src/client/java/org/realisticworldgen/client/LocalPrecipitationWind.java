package org.realisticworldgen.client;

/** Pure packet-wind projection shared by local precipitation visuals. Wind is the direction the air travels. */
final class LocalPrecipitationWind {
    private static final double RAIN_RESPONSE=10,RAIN_LIMIT=1.35;
    private static final double SNOW_RESPONSE=6,SNOW_LIMIT=.72;
    /** Blizzard flakes cross the camera at storm speed rather than drifting like ordinary snowfall. */
    static final double BLIZZARD_SNOW_RESPONSE=24,BLIZZARD_SNOW_LIMIT=2.4;
    private static final double HAIL_RESPONSE=3,HAIL_LIMIT=.42;
    record Drift(double x,double z) {}
    record Motion(double x,double y,double z) {}
    private LocalPrecipitationWind() {}
    static Drift rain(double windX,double windZ){return scaled(windX,windZ,RAIN_RESPONSE,RAIN_LIMIT);}
    static Drift snow(double windX,double windZ,double sway){
        return snow(windX,windZ,sway,SNOW_RESPONSE,SNOW_LIMIT);
    }
    static Drift blizzardSnow(double windX,double windZ,double sway){
        return snow(windX,windZ,sway,BLIZZARD_SNOW_RESPONSE,BLIZZARD_SNOW_LIMIT);
    }
    /** Exact velocity reapplied to tracked blizzard flakes each tick, after the vanilla particle has damped it. */
    static Motion blizzardMotion(double windX,double windZ,double sway,double fallUnit) {
        var horizontal=blizzardSnow(windX,windZ,sway);
        return new Motion(horizontal.x,blizzardSnowFall(fallUnit),horizontal.z);
    }
    private static Drift snow(double windX,double windZ,double sway,double response,double limit){
        double length=Math.hypot(windX,windZ);
        if(length<1e-9)return new Drift(sway,0);
        var along=scaled(windX,windZ,response,limit-Math.abs(sway));
        return new Drift(along.x-windZ/length*sway,along.z+windX/length*sway);
    }
    static Drift hail(double windX,double windZ,double sway){
        double length=Math.hypot(windX,windZ);
        if(length<1e-9)return new Drift(sway,0);
        var along=scaled(windX,windZ,HAIL_RESPONSE,HAIL_LIMIT-Math.abs(sway));
        return new Drift(along.x-windZ/length*sway,along.z+windX/length*sway);
    }

    /** Always-negative fall speed; a malformed random input cannot make rain rise. */
    static double rainFall(double unit){return -.52-.18*Math.clamp(unit,0,1);}

    /** Still descends after the vanilla provider's maximum +.05 random velocity, while reading almost horizontally. */
    static double blizzardSnowFall(double unit){return -.052-.023*Math.clamp(unit,0,1);}

    /** Roll that gives the bottom of a camera-facing streak the same screen-side displacement as its trajectory. */
    static double screenLean(double dx,double dz,double dy,double forwardX,double forwardZ) {
        double horizontalView=Math.hypot(forwardX,forwardZ);
        if(horizontalView<1e-9)return 0;
        double screenRight=(-dx*forwardZ+dz*forwardX)/horizontalView;
        return Math.atan2(screenRight,Math.max(.05,-dy));
    }

    private static Drift scaled(double x,double z,double response,double limit) {
        if(!Double.isFinite(x)||!Double.isFinite(z))return new Drift(0,0);
        double length=Math.hypot(x,z),scale=response;
        if(length*scale>limit)scale=limit/length;
        return new Drift(x*scale,z*scale);
    }
}
