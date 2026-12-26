package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.GlobeChart;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;

import static org.junit.jupiter.api.Assertions.*;

class GlobeLimbReplayTests {
    private static final int SIZE=256, SIDE=16384;
    private static final MapRaster.Scene EMPTY=new MapRaster.Scene(List.of(),List.of());

    // A range straddles the +Z/+X fold. A narrow valley leaves low terrain
    // behind the first crest, so a front-face check alone cannot pick it.
    private static GlobeChart ridge(boolean wrapped) {
        int n=384;
        var land=new byte[n*n];
        var height=new short[n*n];
        for(int z=0;z<n;z++) for(int x=0;x<n;x++) {
            double d=Math.hypot((x-238.5)/14,(z-191.5)/38);
            int rise=x>=232&&x<237?0:(int)(320*Math.clamp(1.5-1.5*d,0,1));
            height[z*n+x]=(short)(63+(rise>0?rise:x%38<19?-18:28));
            land[z*n+x]=(byte)(rise>0?6:x%38<19?0:4);
        }
        return new GlobeChart(SIDE,63,wrapped,n,land,height,List.of());
    }

    private static MapRaster.Camera pose(MapCamera camera) {
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,GlobeDesk.skyStyle(MapStyle.defaults()),4);
    }

    private static void checkLimb(MapRaster.Camera view,GlobeChart chart,int[] page) {
        int peaks=0,hidden=0;
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            double u=x+.5,v=y+.5;
            var hit=MapInteraction.pick(SIZE,view,u,v,chart);
            boolean painted=page[y*SIZE+x]!=view.style().background();
            if(painted!=(hit!=null)) fail("Terrain and ray disagree at "+x+","+y);
            if(hit==null) continue;
            var front=WrappedMap.screen(SIZE,view,hit[0],hit[1],chart);
            var flat=MapInteraction.pick(SIZE,view,u,v);
            if(flat==null) peaks++;
            else if(Math.hypot(flat[0]-hit[0],flat[1]-hit[1])>1) {
                // Count only displaced rays that actually occlude a lower point.
                var back=WrappedMap.screen(SIZE,view,flat[0],flat[1],chart);
                if(Math.hypot(back[0]-u,back[1]-v)<1e-6) {
                    assertTrue(front[2]>back[2],"Expected the nearer crest to win");
                    assertEquals(0,back[3],"A lower point on the same ray is occluded");
                    hidden++;
                }
            } else continue;
            assertEquals(1,front[3]);
            assertEquals(u,front[0],1e-6);
            assertEquals(v,front[1],1e-6);
        }
        assertTrue(peaks>0,"No raised silhouette beyond the cube");
        assertTrue(hidden>0,"Range never occluded the lower face");
    }

    @Test void inverseDragRestoresTheRaisedLimbAfterReusingACloseFrame() {
        for(boolean wrap:new boolean[]{false,true}) {
            var camera=new MapCamera(wrap?MapProjection.wrapped(SIDE):MapProjection.bounded(SIDE));
            var chart=ridge(wrap);
            var start=pose(camera);
            var buffer=WrappedMap.render(SIZE,start,EMPTY,null,chart);
            var first=buffer.clone();
            checkLimb(start,chart,buffer);
            var spin=new GlobeSpin();
            spin.grab(camera,start,0);
            spin.drag(camera,29,-9,SIZE,1,16_000_000);
            camera.zoomTo(start.span()/1.105,false);
            var turn=pose(camera);
            assertNull(MapFramePolicy.preview(start,turn));
            assertSame(buffer,WrappedMap.render(SIZE,turn,EMPTY,buffer,chart));
            checkLimb(turn,chart,buffer);

            camera.zoomTo(start.span()/2.1,false);
            var close=pose(camera);
            assertSame(buffer,WrappedMap.render(SIZE,close,EMPTY,buffer,chart));
            GlobeHalo.paint(buffer,SIZE,close);
            MapFramePolicy.nativePixels(buffer);
            camera.zoomTo(start.span(),false);
            spin.drag(camera,-29,9,SIZE,1,32_000_000);
            spin.release(32_000_000,false);
            var back=pose(camera);
            assertEquals(start.yaw(),back.yaw(),1e-14);
            assertEquals(start.pitch(),back.pitch(),1e-14);
            var wanted=new MapFramePolicy.Source(chart,back,1);
            var shown=new MapFramePolicy.Source(chart,turn,1);
            var late=new MapFramePolicy.Source(chart,close,1);
            assertFalse(late.usable(wanted,shown,true));
            assertFalse(late.usable(wanted,shown,false));
            assertSame(buffer,WrappedMap.render(SIZE,back,EMPTY,buffer,chart));
            assertArrayEquals(first,buffer);
        }
    }
}
