package org.realisticworldgen.client;

/** Layout in local map pixels. The return value is unchanged for an ineligible marker. */
final class HazardMarker {
    private HazardMarker() {}

    static int calloutY(int x,int y,int playerX,int playerY,int size) {
        if(x<7||x>=size-7||y<0||y>=size||Math.abs(x-playerX)>=21||Math.abs(y-playerY)>=21) return y;
        int step=y>playerY?24:-24;
        if(clear(x,playerY+step,size)) return playerY+step;
        if(clear(x,playerY-step,size)) return playerY-step;
        return y;
    }

    private static boolean clear(int x,int y,int size) {
        return y>=11&&y<size-11&&(x<=size-40||y>=40);
    }
}
