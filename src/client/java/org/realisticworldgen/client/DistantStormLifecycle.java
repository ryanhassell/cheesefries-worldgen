package org.realisticworldgen.client;
/** Continuous visual staging from the packet track: leading anvil first, curtain strongest near passage. */
final class DistantStormLifecycle{
 record Phase(double anvilScale,double curtainScale){}
 private DistantStormLifecycle(){}
 static Phase phase(double dx,double dz,double motionX,double motionZ){double d=Math.hypot(dx,dz),m=Math.hypot(motionX,motionZ);if(d<1||m<1e-6)return new Phase(1,1);double approach=-(dx*motionX+dz*motionZ)/(d*m);double far=Math.clamp((d-120)/360,0,1),near=1-far;return new Phase(1+.38*Math.max(0,approach)*far-.16*Math.max(0,-approach),.58+.42*near*(.7+.3*Math.max(0,approach)));}
}
