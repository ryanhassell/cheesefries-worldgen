package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;

/** One-tick bridge from the authoritative Air.State wind to legacy block-anchored thermal plume tickers. */
final class PlumeWind implements AirEffect {
    static final double CALM=.002,MAX_WIND=.060;
    record Velocity(double x,double z) {}
    private static ClientLevel level;
    private static double windX,windZ;
    @Override public String name(){return "thermal plume wind";}
    @Override public double cap(){return 0;}
    @Override public double want(Air.State air){level=air.level;windX=air.windX;windZ=air.windZ;return 0;}
    @Override public void emit(Air.State air,double share) {}
    static Velocity velocity(ClientLevel expected,double factor){return expected==level?velocity(windX,windZ,factor):new Velocity(0,0);}
    static Velocity velocity(double x,double z,double factor){
        double speed=Math.hypot(x,z);if(speed<CALM||factor<=0)return new Velocity(0,0);
        double scale=Math.min(speed,MAX_WIND)/speed*factor;return new Velocity(x*scale,z*scale);
    }
}
