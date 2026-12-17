package org.realisticworldgen.client;

/** Pure gates for cues that need real dry-climate or terrain evidence beyond a wet neighborhood byte. */
final class DistantStormAtmosphere {
    static final double VIRGA_RAIN=.35,VIRGA_WARM=.70,TERRAIN_WIND=.005;
    static final int TERRAIN_RISE=8,LEE_DROP=3;
    enum Cue {CURTAIN,VIRGA,TERRAIN_CLOUD}
    record Evidence(boolean dryClimate,double temperature,int upwindTop,int centerTop,int downwindTop,double wind) {}
    private DistantStormAtmosphere() {}
    static Cue classify(DistantStormLayout.Cue storm,Evidence evidence){
        if(storm.rain()>=VIRGA_RAIN&&storm.snow()<storm.rain()*.25&&evidence.dryClimate&&evidence.temperature>=VIRGA_WARM)
            return Cue.VIRGA;
        if(storm.strength()>=.25&&evidence.wind>=TERRAIN_WIND
                &&evidence.centerTop-evidence.upwindTop>=TERRAIN_RISE
                &&evidence.centerTop-evidence.downwindTop>=LEE_DROP)return Cue.TERRAIN_CLOUD;
        return Cue.CURTAIN;
    }
}
