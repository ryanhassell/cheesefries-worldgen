package org.realisticworldgen.client;

import java.util.Map;

/** Loaded terrain under storm curtains and along their sight lines. */
final class DistantStormTerrainSight {
    static final int UNKNOWN=Integer.MIN_VALUE;
    @FunctionalInterface interface ColumnTop {int top(int x,int z);}
    private DistantStormTerrainSight() {}

    /** Resolve one anchor per cue per emission. UNKNOWN skips this point before profile construction. */
    static int anchorGround(DistantStormLayout.Cue cue, int ground, int maxY, ColumnTop columns,
                            Map<DistantStormLayout.Cue, Integer> anchors) {
        // A ceiling block cannot be the fallback for a missing centre, even on the first visible point.
        if (ground >= maxY) return UNKNOWN;
        int anchor = anchors.computeIfAbsent(cue, c -> {
            int centre = columns.top((int) Math.floor(c.x()), (int) Math.floor(c.z()));
            return centre == UNKNOWN ? ground : centre;
        });
        return anchor >= maxY ? UNKNOWN : anchor;
    }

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
