package org.realisticworldgen.client;

/** Pure bounded footprint for precipitation descending from one coherent distant cloud base. */
final class DistantStormCurtainGeometry {
    record Sample(double dx,double dz) {}
    private DistantStormCurtainGeometry() {}
    static Sample sample(int index,int count,double strength,long time,double windX,double windZ){
        return sample(index,count,strength,time,windX,windZ,1);
    }
    static Sample sample(int index,int count,double strength,long time,double windX,double windZ,double scale){
        if(index<0||count<1||index>=count)throw new IllegalArgumentException("invalid curtain sample");
        double storm=Math.clamp(strength,0,1),width=(18+25*storm)*Math.clamp(scale,.5,1.1);
        double across=(fraction(index*.6180339887498949+.19)*2-1)*width;
        // Several overlapping slanted bands read as a curtain while their phase moves without packet-to-packet jumps.
        double along=(fraction(index*.414213562373095+.37)*2-1)*(7+6*storm)+Math.sin(time*.012+index*1.7)*2.5;
        double wx=windX,wz=windZ,length=Math.hypot(wx,wz);if(length<1e-9){wx=1;wz=0;length=1;}wx/=length;wz/=length;
        return new Sample(wx*along-wz*across,wz*along+wx*across);
    }
    private static double fraction(double value){return value-Math.floor(value);}
}
