package org.realisticworldgen.client;

import java.util.function.Supplier;

/** One-entry identity cache: enough to share the sky and particle reads without retaining world state. */
final class SameTickStormCueCache<T> {
    private Object level;private long epoch,time,localTick,x,z;private T value;
    T get(Object nextLevel,long nextEpoch,long nextTime,long nextLocalTick,double nextX,double nextZ,Supplier<T> factory) {
        long nx=Double.doubleToLongBits(nextX),nz=Double.doubleToLongBits(nextZ);
        if(value==null||level!=nextLevel||epoch!=nextEpoch||time!=nextTime||localTick!=nextLocalTick||x!=nx||z!=nz) {
            level=nextLevel;epoch=nextEpoch;time=nextTime;localTick=nextLocalTick;x=nx;z=nz;value=factory.get();
        }
        return value;
    }
    void clear(){level=null;value=null;}
}
