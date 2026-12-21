package org.realisticworldgen.client;

/** A falling local streak has no entity physics. Limit its whole interpolated step to open sky. */
final class RainStreakBounds {
    private RainStreakBounds() {}

    interface Surface {int firstOpen(int x,int z);}

    static float clip(Surface surface,double floor,float size,double x,double z,double nx,double ny,double nz) {
        // Local wind is capped at 1.35 blocks/tick. Never scan a malformed jump.
        double dx=nx-x,dz=nz-z;
        if(!(Math.abs(dx)<=2&&Math.abs(dz)<=2&&ny>floor)) return 0;
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        int endX=(int)Math.floor(nx),endZ=(int)Math.floor(nz);
        int sx=Integer.compare(endX,bx),sz=Integer.compare(endZ,bz);
        // Visit only crossed columns. A slanted drop can skip a one-block
        // eave between endpoints or just miss the corner of a higher roof.
        for(;;) {
            floor=Math.max(floor,surface.firstOpen(bx,bz));
            if(ny<=floor) return 0;
            if(bx==endX&&bz==endZ) break;
            double tx=bx==endX?Double.POSITIVE_INFINITY:((sx>0?bx+1:bx)-x)/dx;
            double tz=bz==endZ?Double.POSITIVE_INFINITY:((sz>0?bz+1:bz)-z)/dz;
            if(tx<=tz) bx+=sx;
            if(tz<=tx) bz+=sz;
        }
        // The 16px sprite occupies its middle four columns. Include a half
        // texel of filtering at any roll (1 / hypot(1, 2.5 / 8) > .95).
        return (float)Math.min(size,.95*(ny-floor));
    }
}
