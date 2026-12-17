package org.realisticworldgen.client;

/** Three-sample loaded-column horizon test for distant cloud and curtain points. */
final class DistantStormTerrainSight {
    static final int UNKNOWN=Integer.MIN_VALUE;
    @FunctionalInterface interface ColumnTop {int top(int x,int z);}
    private DistantStormTerrainSight() {}

    static boolean visible(double eyeX,double eyeY,double eyeZ,double x,double y,double z,ColumnTop columns) {
        for(int step=1;step<=3;step++){
            double t=step*.25;
            int bx=(int)Math.floor(eyeX+(x-eyeX)*t),bz=(int)Math.floor(eyeZ+(z-eyeZ)*t);
            int top=columns.top(bx,bz);
            if(top==UNKNOWN||top+1>=eyeY+(y-eyeY)*t)return false;
        }
        return true;
    }
}
