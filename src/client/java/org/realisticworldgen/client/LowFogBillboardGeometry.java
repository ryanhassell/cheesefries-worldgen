package org.realisticworldgen.client;
/** Pure bounded, wind-advected placement for foot-level fog layers. */
final class LowFogBillboardGeometry{record Sample(double dx,double dz,double height){}private LowFogBillboardGeometry(){}static Sample sample(int index,int count,long time,double windX,double windZ){if(index<0||count<1||index>=count)throw new IllegalArgumentException("invalid fog sample");double a=index*2.399963229728653+time*.006,r=3+15*Math.sqrt((index+.5)/count),drift=Math.sin(time*.018+index)*2;return new Sample(Math.cos(a)*r+windX*drift,Math.sin(a)*r+windZ*drift,.2+2.3*((index*.6180339887498949+.17)%1));}
 /** Continuous-height exposure for a sampled billboard column. {@code firstFreeY} is the first free block above the
  *  MOTION_BLOCKING roof, including leaves; a fractional point below that plane is still roofed. */
 static boolean skyExposed(int firstFreeY,double sampleY){if(!Double.isFinite(sampleY))throw new IllegalArgumentException("invalid fog height");return sampleY>=firstFreeY;}}
