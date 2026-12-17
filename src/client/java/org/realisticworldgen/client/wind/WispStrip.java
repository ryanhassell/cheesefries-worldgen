package org.realisticworldgen.client.wind;

/** The camera-facing strip of one wisp: a thin flat line that always shows its face to the viewer, like a pen line in
 *  the air. Pure geometry: the polyline is snapped to the 1/16 block grid, consecutive duplicates are dropped, and at
 *  every vertex the side vector is normalize(tangent x (P - camera)), so the strip plane contains the tangent and is as
 *  square to the viewer as the tangent allows. All output coordinates are relative to the camera, as floats. */
public final class WispStrip {
    public static final int MAX=WispTuning.TRAIL_TICKS*WispTuning.SUBSAMPLES+3;

    /** Snapped polyline centres in world space, and the taper and tail parameters of each kept point. */
    public final double[] cx=new double[MAX],cy=new double[MAX],cz=new double[MAX],taper=new double[MAX],tail=new double[MAX];
    /** Strip edges relative to the camera, and the packed ARGB colour of each pair. */
    public final float[] lx=new float[MAX],ly=new float[MAX],lz=new float[MAX],rx=new float[MAX],ry=new float[MAX],rz=new float[MAX];
    public final int[] color=new int[MAX];
    public int n;

    /** Width profile along the line: 0 at both ends, wide and round in the middle. */
    public static double taper(double t) {return Math.pow(Math.max(0,Math.sin(Math.PI*Math.clamp(t,0,1))),.6);}
    /** Opacity profile: a bright head and a long fading tail; s is 1 at the head and 0 at the oldest trail tick. */
    public static double tailAlpha(double s) {return Math.pow(Math.clamp(s,0,1),WispTuning.TAIL_EXPONENT);}
    public static double snap(double v) {return Math.rint(v/WispTuning.GRID)*WispTuning.GRID;}

    /** Builds the strip from {@code count} points, oldest first, seen from the camera. {@code opacity} is the whole
     *  wisp's fade, 0 to 1. Returns the number of strip pairs, also kept in {@link #n}; fewer than two means nothing to draw. */
    public int build(double[] x,double[] y,double[] z,int count,double camX,double camY,double camZ,double opacity) {
        return build(x,y,z,count,camX,camY,camZ,opacity,WispTuning.TRAIL_TICKS);
    }

    /** As above, with the trail's length in vertex steps: the tail fades to nothing over {@code window} steps. */
    public int build(double[] x,double[] y,double[] z,int count,double camX,double camY,double camZ,double opacity,int window) {
        n=0;
        if(count<2)return 0;
        double span=Math.max(1,count-1);
        for(int j=0;j<count;j++) {
            double sx=snap(x[j]),sy=snap(y[j]),sz=snap(z[j]);
            if(n>0&&sx==cx[n-1]&&sy==cy[n-1]&&sz==cz[n-1])continue;
            cx[n]=sx;cy[n]=sy;cz[n]=sz;
            taper[n]=taper(j/span);
            // The trail is always `window` ticks long: a younger wisp's oldest point is already partly bright.
            tail[n]=1-(count-1-j)/(double)Math.max(1,window);
            n++;
        }
        if(n<2) {n=0;return 0;}
        double tx=0,ty=0,tz=0,sx=0,sy=0,sz=0;
        boolean haveTangent=false,haveSide=false;
        for(int i=0;i<n;i++) {
            int a=Math.max(0,i-1),b=Math.min(n-1,i+1);
            double dx=cx[b]-cx[a],dy=cy[b]-cy[a],dz=cz[b]-cz[a],dl=Math.sqrt(dx*dx+dy*dy+dz*dz);
            if(dl>=1e-4) {tx=dx/dl;ty=dy/dl;tz=dz/dl;haveTangent=true;}
            else if(!haveTangent) {
                int e=i==0?1:i;
                dx=cx[e]-cx[e-1];dy=cy[e]-cy[e-1];dz=cz[e]-cz[e-1];dl=Math.sqrt(dx*dx+dy*dy+dz*dz);
                tx=dx/dl;ty=dy/dl;tz=dz/dl;haveTangent=true;
            }
            double px=cx[i]-camX,py=cy[i]-camY,pz=cz[i]-camZ;
            double ex=ty*pz-tz*py,ey=tz*px-tx*pz,ez=tx*py-ty*px,el=Math.sqrt(ex*ex+ey*ey+ez*ez);
            if(el>1e-9) {
                ex/=el;ey/=el;ez/=el;
                // Keep the side vector from flipping where the tangent crosses the line of sight.
                if(haveSide&&ex*sx+ey*sy+ez*sz<0) {ex=-ex;ey=-ey;ez=-ez;}
                sx=ex;sy=ey;sz=ez;haveSide=true;
            } else if(!haveSide) {
                // Looking straight along the line: any perpendicular will do.
                double ax=Math.abs(tx)<.9?1:0,ay=ax==1?0:1;
                ex=ty*0-tz*ay;ey=tz*ax-tx*0;ez=tx*ay-ty*ax;el=Math.sqrt(ex*ex+ey*ey+ez*ez);
                sx=ex/el;sy=ey/el;sz=ez/el;haveSide=true;
            }
            double dist=Math.max(1e-3,Math.sqrt(px*px+py*py+pz*pz));
            double half=Math.max(WispTuning.MIN_HALF_WIDTH,WispTuning.HALF_WIDTH_PER_BLOCK*dist)*taper[i];
            lx[i]=(float)(px+sx*half);ly[i]=(float)(py+sy*half);lz[i]=(float)(pz+sz*half);
            rx[i]=(float)(px-sx*half);ry[i]=(float)(py-sy*half);rz[i]=(float)(pz-sz*half);
            int alpha=(int)Math.round(255*Math.clamp(opacity*WispTuning.HEAD_ALPHA*tailAlpha(tail[i]),0,1));
            color[i]=alpha<<24|0xffffff;
        }
        return n;
    }
}
