package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;

/** Atmospheric scattering at the silhouette of the finished globe, including raised shelves.
 * Paint straight ARGB on the terrain worker, before MapFramePolicy.nativePixels. */
final class GlobeHalo {
    private GlobeHalo() {}

    // A one-pixel guard keeps the texture boundary from becoming a false horizon.
    // Five units per axial step, seven diagonally. At the 1024 texture cap even a
    // completely empty frame stays well within a signed short.
    private static final int FAR=16384;
    private static final AtomicReference<short[]> SPARE=new AtomicReference<>();

    static void paint(int[] pixels,int size,MapRaster.Camera camera) {
        if(camera.regional()||size<2) return;
        int sky=camera.style().background();
        int stride=size+2, needed=stride*stride;
        short[] distance=SPARE.getAndSet(null);
        if(distance==null||distance.length<needed) distance=new short[needed];
        Arrays.fill(distance,0,stride,(short)FAR);
        Arrays.fill(distance,needed-stride,needed,(short)FAR);

        // Two linear chamfer sweeps. Only sky texels need distance comparisons.
        // The mask comes from this frame, so it follows turns and relief without
        // re-projecting a mesh or looking for the nearest edge at every pixel.
        int p=0;
        for(int y=1;y<=size;y++) {
            int row=y*stride;
            distance[row]=distance[row+size+1]=FAR;
            for(int i=row+1;i<=row+size;i++) {
                if(pixels[p++]!=sky) {
                    distance[i]=0;
                    continue;
                }
                int up=i-stride;
                int axis=Math.min(distance[i-1],distance[up])+5;
                int diagonal=Math.min(distance[up-1],distance[up+1])+7;
                distance[i]=(short)Math.min(axis,diagonal);
            }
        }
        // The outer haze broadens more slowly than the globe during close inspection.
        int reach=Math.max(4,(int)Math.round(size*.055*Math.sqrt(camera.zoom())));
        int[] glow=ramp(reach*5,sky);
        boolean rim=camera.layer()==MapRaster.Layer.RELIEF&&camera.style().palette()==MapStyle.Palette.NATURAL;
        for(int y=size;y>=1;y--) {
            int row=y*stride;
            for(int i=row+size;i>row;i--) {
                --p;
                int down=i+stride;
                if(distance[i]==0) {
                    // Only the last opaque texel touches the pale limb. Exclude
                    // the guard so a cropped face stays full bleed at high zoom.
                    if(rim&&(skyAt(distance[i+1])||skyAt(distance[down])
                            ||skyAt(distance[i-1])||skyAt(distance[i-stride])))
                        pixels[p]=over(0x44c2eeff,pixels[p]);
                    continue;
                }
                int axis=Math.min(distance[i+1],distance[down])+5;
                int diagonal=Math.min(distance[down-1],distance[down+1])+7;
                int d=Math.min(distance[i],Math.min(axis,diagonal));
                distance[i]=(short)d;
                if(d<glow.length) pixels[p]=glow[d];
            }
        }
        SPARE.compareAndSet(null,distance);
    }

    private static boolean skyAt(int distance) {return distance>0&&distance!=FAR;}

    // A fine ice-blue limb, a saturated azure band, then a wider indigo tail.
    // Resolve the custom sky and all interpolation once per distance, never per texel.
    private static final int[] COLORS={0xefbcf5ff,0xd05cd9ff,0x9c2f9eff,0x532472f4,0x1b2156cc,0x0016379a};
    private static final double[] STOPS={0,.048,.14,.32,.60,1};

    private static int[] ramp(int limit,int sky) {
        int[] glow=new int[limit];
        int j=1;
        for(int i=5;i<limit;i++) {
            double t=(i-5.)/(limit-5.);
            while(t>STOPS[j]) j++;
            double f=(t-STOPS[j-1])/(STOPS[j]-STOPS[j-1]);
            int argb=0;
            for(int shift=0;shift<=24;shift+=8) {
                int a=COLORS[j-1]>>>shift&255,b=COLORS[j]>>>shift&255;
                argb|=(int)Math.round(a+(b-a)*f)<<shift;
            }
            glow[i]=over(argb,sky);
        }
        return glow;
    }

    // The normal desktop sky is transparent over the star texture. A custom
    // background is already in the raster and must retain its coverage.
    private static int over(int top,int bottom) {
        int a=top>>>24;
        if(a==0) return bottom;
        if((bottom>>>24)==0) return top;
        int b=((bottom>>>24)*(255-a)+127)/255;
        int alpha=a+b, result=alpha<<24;
        for(int shift=0;shift<24;shift+=8) {
            int sum=(top>>>shift&255)*a+(bottom>>>shift&255)*b;
            result|=((sum+alpha/2)/alpha)<<shift;
        }
        return result;
    }
}
