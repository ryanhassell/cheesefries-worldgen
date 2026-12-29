package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class AtlasNarrowRiverTests {
    // Bounded Small 847. Odd-block samples of model water above the bed,
    // chunks (-351,-71)..(-348,-68). Only the footprint comes from the model.
    private static final long[] REACH={
        0xc0e070381c0f0703L,0x0100000000000000L,0,0,
        0x80,0x301018080c060703L,0,0,
        0,0xe0,0x000080c040300f01L,0x0201010000000000L,
        0,0,0,0x000000c0e0380806L
    };

    private static boolean connected(int n,java.util.function.IntPredicate wet) {
        int start=n/2-(int)Math.round(12*n/384.0),end=n/2+(int)Math.round(22*n/384.0)-1;
        var queue=new ArrayDeque<Integer>();
        var seen=new BitSet(n*n);
        for(int x=start-12;x<=start+12;x++) queue.add(start*n+x);
        while(!queue.isEmpty()) {
            int p=queue.remove();
            if(seen.get(p)||p/n<start||p/n>end||Math.abs(p%n-p/n)>12||!wet.test(p)) continue;
            if(p/n==end) return true;
            seen.set(p);
            for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++) queue.add(p+j*n+i);
        }
        return false;
    }

    private static boolean ink(int pixel,boolean ice) {
        return switch(pixel&0xffffff) {
            case 0x68a29b,0xa7c9aa,0x57948b -> !ice;
            case 0xd4e7d8,0x7fa7ad,0xaacbd0,0xe0eee1,0x92b7bc -> ice;
            default -> false;
        };
    }

    private static void reach(boolean ice) {
        var readings=new HashMap<Long,AtlasShores.Mask>();
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<REACH.length;i++) {
            long bits=REACH[i];
            var s=new AtlasSample(-351+i%4,-71+i/4,352,349,0,0,bits==0?"minecraft:plains":"minecraft:river",
                    0,0,0,0,0,0,0,0,0,0,bits==0?0:AtlasSample.RIVER);
            cells.add(new AtlasStore.Cell(s,1));
            readings.put(AtlasShores.key(s),new AtlasShores.Mask(bits,ice?bits:0));
        }
        var scene=new MapRaster.Scene(cells,List.of());
        var press=new AtlasPress();
        for(int n:new int[]{192,306,432}) for(int dx:new int[]{0,1,-1}) {
            var c=new MapRaster.Camera(true,0,0,1,-5584+dx,-1104,384,16384,63,MapRaster.Layer.RELIEF,
                    MapStyle.defaults(),0,MapProjection.bounded(16384));
            var mask=AtlasInk.survey(n,c,scene,readings);
            int[] out=new int[n*n];
            press.print(n,c,mask,out,null,null,null,null,true,List.of(),cells);
            assertTrue(connected(n,p->AtlasPress.wet(mask[p])),"disconnected input");
            assertTrue(connected(n,p->ink(out[p],ice)),"broken stream at "+n+" dx="+dx);
            // At exactly one pixel per local sample, the diagonal bend
            // must not grow a pond several pixels to the east.
            if(n==192&&dx==0) {
                for(int y=92;y<=100;y++) for(int x=90;x<=106;x++) {
                    int p=y*n+x;
                    if(!ink(out[p],ice)) continue;
                    boolean nearby=false;
                    for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++) nearby|=AtlasPress.wet(mask[p+j*n+i]);
                    assertTrue(nearby,"inflated bend at "+x+","+y);
                }
            }
            for(int p=0;p<out.length;p++) if(mask[p]==0&&out[p]!=0) fail("unexplored pixel "+p);
        }
    }

    @Test void localStreamSurvivesTheWash() {reach(false);}
    @Test void frozenStreamKeepsTheSameCrossing() {reach(true);}

    @Test void isolatedWetSpecksAndDryBreaksAreNotAStream() {
        int n=192;
        var c=new MapRaster.Camera(true,0,0,1,-5584,-1104,384,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.bounded(16384));
        byte[] mask=new byte[n*n];
        Arrays.fill(mask,(byte)8);
        int center=n/2*(n+1);
        mask[center]=7;
        for(int i=8;i<50;i++) mask[center-i*n]=mask[center+i*n]=7;
        int[] out=new int[n*n];
        new AtlasPress().print(n,c,mask,out,null,null,null,null,true,List.of());
        assertFalse(connected(n,p->ink(out[p],false)));
        for(int y=-3;y<=3;y++) for(int x=-6;x<=6;x++) assertFalse(ink(out[center+y*n+x],false));
    }
}
