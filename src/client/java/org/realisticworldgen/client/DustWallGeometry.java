package org.realisticworldgen.client;

import org.realisticworldgen.client.clouds.FarPlane;
import org.realisticworldgen.client.clouds.HazeModel;

/** The geometry of a haboob's dust wall, with no game in it so every rule can be tested.
 *
 *  A few long CURTAINS, not particles: {@link #SHEETS} sheets across the wind, one at the face and the rest 25, 50 and 75 blocks behind
 *  it, each {@link #COLUMNS} columns by {@link #ROWS} rows along the {@link DustWallLook#WIDTH}-block front. The foot of every sheet
 *  is sunk {@link #SINK} blocks under the ground (the ground the loaded chunks report, the wall's last ground where they do not);
 *  the top is a scrolling 1D noise between {@link #TOP_MIN} and {@link #TOP_MAX} blocks, so the crest rolls and is ragged. Every vertex
 *  carries {@code alpha = DustWallLook.heightDensity x DustWallLook.edgeDensity x noise}, so the sheet is dense at its foot and goes to
 *  nothing at its top row and at both ends. The sheets are textured with a tileable soft-billow alpha noise whose UVs scroll up and back
 *  at a different speed per sheet, so the face churns; a ring of big billow heads along the crest breaks the silhouette.
 *
 *  Colour: the sand tint, darker at the foot than at the crest, pulled toward the fog colour by {@link HazeModel#aerial} ONLY. The
 *  whiteout term of the haze model is never used: it is full at a fog end of 48 blocks or less and would erase the wall inside a storm.
 *  Vertices are camera-relative and compressed by {@link FarPlane#compressView}, which keeps a far wall inside the depth range at its
 *  true angle. This is the {@link StormFunnelRenderer} route (no vanilla fog, no lightmap, soft alpha kept), not the particle engine,
 *  whose shader discards alpha under 0.1 and fogs everything past the render distance to the fog colour. */
final class DustWallGeometry {
    static final int SHEETS=4,COLUMNS=48,ROWS=6,BILLOWS=48;
    /** How far behind the face each sheet stands, blocks. */
    static final double[] BACK={0,25,50,75};
    /** How opaque each sheet is at its densest: the face is the strongest, the sheets behind it thicken the body without hiding the sky. */
    static final float[] SHEET_ALPHA={.92F,.80F,.70F,.60F};
    /** How far the foot is sunk under the ground, blocks. */
    static final double SINK=4;
    /** The crest's height above the ground, blocks, between these. */
    static final double TOP_MIN=60,TOP_MAX=110;
    /** The texture repeats every this many blocks (the soft billows are large; a 48-block tile read as sandpaper in the software preview). */
    static final double TILE=80;
    /** UV speeds in tiles a second, per sheet: along the front and upward. Different on every sheet so the face churns. */
    static final double[] U_SPEED={.012,-.008,.010,-.006},V_SPEED={.033,.023,.042,.027};
    /** The row heights as a fraction of the sheet's height above the ground (row 0 is the sunk foot, which sits at ground - SINK). */
    static final double[] ROW_UP={0,.07,.22,.42,.64,.84,1};
    /** A vertex nearer the eye than the first is clear and one past the second is whole: a sheet on the lens would be a full-screen layer. */
    static final double NEAR_CLEAR=6,NEAR_FULL=30;
    static final int MAX_QUADS=SHEETS*COLUMNS*ROWS+BILLOWS;
    /** Layers: the curtains and the billow heads use their own texture. */
    static final int SHEET=0,BILLOW=1;

    private DustWallGeometry() {}

    /** One layer's vertices: four per quad, camera-relative, UV and ARGB. */
    static final class Mesh {
        final float[] x=new float[MAX_QUADS*4],y=new float[MAX_QUADS*4],z=new float[MAX_QUADS*4],u=new float[MAX_QUADS*4],v=new float[MAX_QUADS*4];
        final int[] argb=new int[MAX_QUADS*4];
        int quads;
        void clear() {quads=0;}
        void put(int i,double px,double py,double pz,double pu,double pv,int c) {
            x[i]=(float)px;y[i]=(float)py;z[i]=(float)pz;u[i]=(float)pu;v[i]=(float)pv;argb[i]=c;
        }
    }

    /** What one frame's wall is built from. {@code ground[sheet][column]} is the world Y of the ground under each grid column. */
    static final class Params {
        double frontX,frontZ,dx=0,dz=1;
        final double[][] ground=new double[SHEETS][COLUMNS+1];
        double camX,camY,camZ,depthFar=2048,time,rain,opacity=1;
        float r=.84F,g=.68F,b=.46F,haze[]={.8F,.8F,.85F};
        /** Sun and storm dimming, 0 to 1. */
        float brightness=1;
    }

    /** The two meshes: {@link #SHEET} (the curtains) and {@link #BILLOW} (the heads). */
    static final class Scene {
        final Mesh[] layers={new Mesh(),new Mesh()};
        int total() {return layers[0].quads+layers[1].quads;}
        void clear() {layers[0].clear();layers[1].clear();}
    }

    // ---- the pure rules ---------------------------------------------------------------------------------------------------------

    /** A smooth 1D value noise in [0, 1]. */
    static double noise(double x,int seed) {
        double f=Math.floor(x);
        double t=x-f;t=t*t*(3-2*t);
        int i=(int)f;
        return hash(i,seed)*(1-t)+hash(i+1,seed)*t;
    }
    private static double hash(int i,int seed) {
        long h=i*0x9E3779B97F4A7C15L+seed*0xBF58476D1CE4E5B9L;
        h=(h^(h>>>30))*0x94D049BB133111EBL;h^=h>>>29;
        return (h&0xFFFFFF)/(double)0x1000000;
    }

    /** The crest's height above the ground at a place along the front and a depth behind the face, at a time in seconds: a slow big
     *  roll plus a quicker small one, each scrolling, always between {@link #TOP_MIN} and {@link #TOP_MAX}. */
    static double top(double along,double back,double time) {
        double slow=noise(along/70+time*.05+back*.013,1),quick=noise(along/23-time*.11+back*.03,2);
        return TOP_MIN+(TOP_MAX-TOP_MIN)*(.6*slow+.4*quick);
    }

    /** The place along the front of grid column {@code c}, blocks from the centre. */
    static double along(int c) {return ((double)c/COLUMNS-.5)*DustWallLook.WIDTH;}

    /** A vertex's alpha before the sheet's own strength: the wall's density at its height and its place along the front, roughened by a
     *  slow noise. 0 at the top (up = 1) and at both ends (across = +-1). */
    static double density(double up,double across,double noise) {
        return DustWallLook.heightDensity(up)*DustWallLook.edgeDensity(across)*(.56+.44*noise);
    }

    /** Windward bulges travel along the front. The crest trails the foot and both ends curl back. */
    static double bend(double t,double time,double across) {
        return 15*(noise(t/66+time*.08,17)-.5)+6*(noise(t/28-time*.12,19)-.5)-16*across*across;
    }

    static double offset(double bend,double up) {
        return bend-12*up*up+8*up*(1-up);
    }

    static double groundOffset(int c,double time) {
        double t=along(c);
        return bend(t,time,t/(DustWallLook.WIDTH*.5));
    }

    /** How much of a vertex the camera is allowed to see, by its distance: clear on the lens, whole beyond {@link #NEAR_FULL}. */
    static double nearFade(double distance) {
        return 1-AirBudget.fade(distance,NEAR_CLEAR,NEAR_FULL);
    }

    /** The colour weight a vertex gets from height: the foot is darker, in the wall's own shadow, the crest is lit. */
    static float shade(double up) {return (float)(.80+.20*Math.pow(Math.clamp(up,0,1),.7));}

    static int pack(double alpha,double r,double g,double b) {
        int a=(int)Math.round(Math.clamp(alpha,0,1)*255),rr=(int)Math.round(Math.clamp(r,0,1)*255),gg=(int)Math.round(Math.clamp(g,0,1)*255),
                bb=(int)Math.round(Math.clamp(b,0,1)*255);
        return a<<24|rr<<16|gg<<8|bb;
    }

    // ---- the build --------------------------------------------------------------------------------------------------------------

    private static final int GRID=(COLUMNS+1)*(ROWS+1);
    private static final float[] gx=new float[GRID],gy=new float[GRID],gz=new float[GRID],gu=new float[GRID],gv=new float[GRID];
    private static final int[] gc=new int[GRID];
    private static final double[] tmp=new double[3];

    /** One vertex, camera-relative and compressed; its haze, near fade and shade applied to {@code argb}. */
    private static int vertex(Params p,int slot,double wx,double wy,double wz,double u,double v,double alpha,double up,double yRef,float brightMul) {
        double dx=wx-p.camX,dy=wy-p.camY,dz=wz-p.camZ;
        double dist=Math.sqrt(dx*dx+dy*dy+dz*dz);
        double horizontal=Math.hypot(dx,dz);
        // The aerial term ONLY: the whiteout term would erase the wall the moment the fog closes in.
        double w=HazeModel.aerial(horizontal,p.camY,wy,yRef,p.rain);
        float s=shade(up)*p.brightness*brightMul;
        double r=p.r*s*(1-w)+p.haze[0]*w,g=p.g*s*(1-w)+p.haze[1]*w,b=p.b*s*(1-w)+p.haze[2]*w;
        FarPlane.compressView(dx,dy,dz,p.depthFar,tmp);
        gx[slot]=(float)tmp[0];gy[slot]=(float)tmp[1];gz[slot]=(float)tmp[2];gu[slot]=(float)u;gv[slot]=(float)v;
        gc[slot]=pack(p.opacity*alpha*nearFade(dist),r,g,b);
        return slot;
    }

    /** Builds the frame's wall into {@code out}. */
    static void build(Params p,Scene out) {
        out.clear();
        if(!(p.opacity>0)) return;
        Mesh sheet=out.layers[SHEET];
        double px=-p.dz,pz=p.dx;
        int[] order=sheetOrder(p);
        for(int si=0;si<SHEETS;si++) {
            int s=order[si];
            for(int c=0;c<=COLUMNS;c++) {
                double t=along(c),across=t/(DustWallLook.WIDTH*.5);
                double x=p.frontX-p.dx*BACK[s]+px*t,z=p.frontZ-p.dz*BACK[s]+pz*t;
                double ground=p.ground[s][c];
                double h=top(t,BACK[s],p.time),bend=bend(t,p.time,across);
                double n=noise(t/35+p.time*.08+s*3.1,5+s);
                for(int r=0;r<=ROWS;r++) {
                    double up=ROW_UP[r];
                    double y=r==0?ground-SINK:ground+up*h;
                    double alpha=SHEET_ALPHA[s]*density(up,across,n)*(r==0?.5:1);
                    double u=t/TILE+U_SPEED[s]*p.time+s*.37,v=(y-ground)/TILE-V_SPEED[s]*p.time+s*.21;
                    double shift=offset(bend,up);
                    vertex(p,c*(ROWS+1)+r,x+p.dx*shift,y,z+p.dz*shift,u,v,alpha,up,ground,1F);
                }
            }
            for(int c=0;c<COLUMNS;c++) {
                for(int r=0;r<ROWS;r++) {
                    int a=c*(ROWS+1)+r,b=(c+1)*(ROWS+1)+r,d=c*(ROWS+1)+r+1,e=(c+1)*(ROWS+1)+r+1;
                    int alpha=Math.max(Math.max(gc[a]>>>24,gc[b]>>>24),Math.max(gc[d]>>>24,gc[e]>>>24));
                    if(alpha<2) continue;
                    int i=sheet.quads*4;
                    put(sheet,i,a);put(sheet,i+1,b);put(sheet,i+2,e);put(sheet,i+3,d);
                    sheet.quads++;
                }
            }
        }
        buildBillows(p,out.layers[BILLOW]);
    }

    /** The sheets far to near for this camera. The wall writes depth (so the clouds behind it are hidden), and a nearer sheet drawn first would
     *  reject the sheets behind it: they are emitted far to near, which is also the order translucent layers must blend in. */
    static int[] sheetOrder(Params p) {
        double along=(p.camX-p.frontX)*p.dx+(p.camZ-p.frontZ)*p.dz;
        Integer[] idx=new Integer[SHEETS];
        for(int s=0;s<SHEETS;s++) idx[s]=s;
        java.util.Arrays.sort(idx,(x,y)->Double.compare(Math.abs(along+BACK[y]),Math.abs(along+BACK[x])));
        int[] out=new int[SHEETS];
        for(int s=0;s<SHEETS;s++) out[s]=idx[s];
        return out;
    }

    private static void put(Mesh m,int i,int slot) {m.put(i,gx[slot],gy[slot],gz[slot],gu[slot],gv[slot],gc[slot]);}

    /** The billow heads: big soft puffs along the crest, each facing the camera about the vertical, so the top is a ragged silhouette
     *  and not a clean line. Their places are hashed from their index, so they do not jump from frame to frame. */
    private static void buildBillows(Params p,Mesh m) {
        m.clear();
        double px=-p.dz,pz=p.dx;
        for(int i=0;i<BILLOWS;i++) {
            double r1=hash(i,11),r2=hash(i,12),r3=hash(i,13),r4=hash(i,14),r5=hash(i,15);
            double t=((i+r1*.8)/BILLOWS-.5)*DustWallLook.WIDTH*.96;
            double across=t/(DustWallLook.WIDTH*.5);
            double back=BACK[0]+(BACK[2]-BACK[0])*r2;
            double x=p.frontX-p.dx*back+px*t,z=p.frontZ-p.dz*back+pz*t;
            // the ground under it, interpolated from the face sheet's grid
            double cf=Math.clamp((t/DustWallLook.WIDTH+.5)*COLUMNS,0,COLUMNS-1e-6);
            int c=(int)cf;double fc=cf-c;
            double ground=p.ground[0][c]*(1-fc)+p.ground[0][c+1]*fc;
            double h=top(t,back,p.time);
            double up=.55+.4*r3;
            double shift=offset(bend(t,p.time,across),up);
            x+=p.dx*shift;z+=p.dz*shift;
            double bob=3*Math.sin(p.time*.6+r5*6.28);
            double cy=ground+up*h+bob;
            double w=32+26*r4,hgt=w*.7;
            // face the camera about the vertical
            double tx=p.camX-x,tz=p.camZ-z,tl=Math.hypot(tx,tz);
            double rx=tl>1e-6?-tz/tl:1,rz=tl>1e-6?tx/tl:0;
            double alpha=.43*DustWallLook.edgeDensity(across)*(.6+.4*r3)*AirBudget.fade(up,.63,1);
            float mul=(float)(.92+.08*r5);
            double[] ox={-.5,.5,.5,-.5},oy={-.5,-.5,.5,.5};
            double[] uu={0,1,1,0},vv={1,1,0,0};
            int q=m.quads*4;
            for(int k=0;k<4;k++) {
                double wx=x+rx*ox[k]*w,wz=z+rz*ox[k]*w,wy=cy+oy[k]*hgt;
                vertex(p,0,wx,wy,wz,uu[k],vv[k],alpha,up,ground,mul);
                m.put(q+k,gx[0],gy[0],gz[0],gu[0],gv[0],gc[0]);
            }
            if((m.argb[q]>>>24)+(m.argb[q+1]>>>24)+(m.argb[q+2]>>>24)+(m.argb[q+3]>>>24)>=4) m.quads++;
        }
    }
}
