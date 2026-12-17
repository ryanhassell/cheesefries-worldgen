package org.realisticworldgen.client;

/** Pure terrain-fit policy for the bounded shadow lattice. */
final class StormShadowTerrain {
    static final int MAX_SPAN=10;
    private StormShadowTerrain() {}
    static double surface(int top,boolean water,double fluidHeight){return water?top+Math.clamp(fluidHeight,0,1):top+1;}
    static boolean fits(double y00,double y01,double y11,double y10){double lo=min(y00,y01,y11,y10),hi=max(y00,y01,y11,y10);return hi-lo<=MAX_SPAN;}
    static double min(double y00,double y01,double y11,double y10){return Math.min(Math.min(y00,y01),Math.min(y11,y10));}
    static double max(double y00,double y01,double y11,double y10){return Math.max(Math.max(y00,y01),Math.max(y11,y10));}
}
