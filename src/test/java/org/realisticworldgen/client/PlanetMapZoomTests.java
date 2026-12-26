package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets;

import static org.junit.jupiter.api.Assertions.*;

class PlanetMapZoomTests {
    @Test void fullFreshSheetStaysVisibleWhileWaitingForFirstAllowedZoomRefresh() {
        int n=32, side=16384;
        byte[] layers=new byte[n*n*3];
        for(int i=0;i<layers.length;i+=3) layers[i]=(byte)210;
        var sheet=new AtmosphereMapPackets.State(1,"test",100,0,0,0,side,n,layers,new byte[0],new byte[0]);
        var camera=new MapCamera(MapProjection.bounded(side));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.zoomAt(6,1,.5,.5,true);
        for(int t=1;t<AtmosphereMapPackets.REQUEST_GAP_TICKS;t++) {
            camera.update(.05,true);
            var shown=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),4);
            assertFalse(PlanetMapCloudOverlayPolicy.requestDue(100+t,100,true));
            assertTrue(PlanetAtmosphereLayer.visible(sheet,shown,0L,t*50_000_000L),
                    "Full coverage and no refresh yet at tick "+t+" span "+shown.span());
        }
    }

    private static AtmosphereMapPackets.State packet(int span,int x,int z) {
        return new AtmosphereMapPackets.State(2,"test",101,0,x,z,span,16,
                new byte[16*16*3],new byte[0],new byte[0]);
    }
    private static MapRaster.Camera pose(MapCamera camera) {
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),4);
    }

    @Test void regionalReplyCannotBecomeGlobeAndCannotRenewOldOverview() {
        var c=new MapCamera(MapProjection.bounded(16384));
        var sky=new PlanetAtmosphereLayer();
        var local=packet(384,0,0);
        sky.receive(local,c.surface(),0);
        assertFalse(PlanetAtmosphereLayer.visible(local,pose(c),0,1));
        assertNull(sky.select(pose(c),1));
        var globe=packet(16384,0,0);
        sky.receive(globe,c.surface(),100);
        sky.receive(local,c.surface(),200);
        assertSame(local,sky.latest());
        var selected=sky.select(pose(c),300);
        assertSame(globe,selected.data());
        assertEquals(100,selected.received());
        assertNull(sky.select(pose(c),15_000_000_100L));
        c.setMode(MapCamera.Mode.REGION,false);
        c.zoomTo(256,false);
        assertSame(local,sky.select(pose(c),15_000_000_100L).data());
        sky.reset();
        assertNull(sky.select(pose(c),301));
        assertNull(sky.latest());
    }

    @Test void offsetFullWidthIsGlobalOnlyOnAWrappedWorld() {
        var p=packet(16384,400,0);
        assertFalse(PlanetAtmosphereLayer.visible(p,pose(new MapCamera(MapProjection.bounded(16384))),0,1));
        assertTrue(PlanetAtmosphereLayer.visible(p,pose(new MapCamera(MapProjection.wrapped(16384))),0,1));
    }

    @Test void partialZoomDoesNotInventCoverageOrForceAnotherPaint() {
        var c=new MapCamera(MapProjection.bounded(16384));
        c.setMode(MapCamera.Mode.REGION,false);
        c.zoomTo(2048,false);
        var sky=new PlanetAtmosphereLayer();
        var regional=packet(3072,0,0);
        sky.receive(regional,c.surface(),0);
        var selected=sky.select(pose(c),1);
        var frame=new PlanetAtmosphereLayer.Frame(regional,pose(c),0,new int[0]);
        c.zoomTo(64,false);
        assertSame(selected,sky.select(pose(c),2));
        assertTrue(frame.aligned(pose(c)));
        c.lookAt(1600,0,false);
        assertNull(sky.select(pose(c),3));
        c.setMode(MapCamera.Mode.GLOBE,false);
        assertFalse(frame.aligned(pose(c)));
    }

    @Test void fractionalCropPinsWeatherToPointerThroughoutEasing() {
        for(int size:new int[]{196,336}) {
            var c=new MapCamera(MapProjection.bounded(16384));
            c.setMode(MapCamera.Mode.REGION,false);
            int px=(int)(size*.735),py=(int)(size*.41);
            double fx=(double)px/size,fy=(double)py/size;
            c.zoomAt(6,1,fx,fy,true);
            for(int i=0;i<120;i++) {
                c.update(1./60,true);
                var view=pose(c);
                double range=view.span()/16384;
                double u=PlanetAtmosphereLayer.start(view,view.centerX(),16384);
                double v=PlanetAtmosphereLayer.start(view,view.centerZ(),16384);
                assertEquals(px,size*(fx-(float)u)/((float)(u+range)-(float)u),.001);
                assertEquals(py,size*(fy-(float)v)/((float)(v+range)-(float)v),.001);
            }
        }
    }

    @Test void onlyAFullyCoveringLocalPacketCanDisplaceAFreshOverview() {
        var c=new MapCamera(MapProjection.bounded(16384));
        c.setMode(MapCamera.Mode.REGION,false);
        var sky=new PlanetAtmosphereLayer();
        var full=packet(16384,0,0);
        var local=packet(384,0,0);
        sky.receive(full,c.surface(),0);
        sky.receive(local,c.surface(),10);
        for(int i=0;i<12;i++) {
            double delta=(i%2==0?-.25:.25);
            c.lookAt(320+delta,0,false);
            c.zoomTo(256+delta*.5,false);
            assertSame(full,sky.select(pose(c),i+10).data());
            c.lookAt(0,0,false);
            c.zoomTo(1152+delta,false);
            assertSame(full,sky.select(pose(c),i+10).data());
        }
        c.zoomTo(256,false);
        assertSame(local,sky.select(pose(c),50).data());
        c.lookAt(160,0,false);
        assertSame(local,sky.select(pose(c),15_000_000_000L).data());
        assertNull(sky.select(pose(c),15_000_000_010L));
    }

    @Test void returnToDetailHasASmallStableInsetAcrossWrappedSeams() {
        var c=new MapCamera(MapProjection.wrapped(16384));
        c.setMode(MapCamera.Mode.REGION,false);
        c.zoomTo(256,false);
        var local=packet(384,8190,0);
        var full=packet(16384,0,0);
        var sky=new PlanetAtmosphereLayer();
        sky.receive(full,c.surface(),0);
        sky.receive(local,c.surface(),1);
        c.lookAt(-8131,0,false); // 63 blocks from the packet centre, 1 block inside
        assertSame(local,sky.request(pose(c),2).data());
        c.lookAt(-8129,0,false);
        var pending=sky.request(pose(c),3);
        assertSame(full,pending.data());
        c.lookAt(-8131,0,false);
        assertSame(pending,sky.select(pose(c),4)); // worker result remains usable
        assertSame(full,sky.request(pose(c),5).data());
        c.lookAt(-8140,0,false);
        assertSame(local,sky.request(pose(c),6).data());
        c.lookAt(-8140,65,false);
        assertSame(full,sky.request(pose(c),7).data());
    }

    @Test void blankMarginBeyondThePlanetCannotReplaceLocalWeatherWithAnOlderOverview() {
        for(int side:new int[]{262144,1048576}) {
            int half=side/2;
            var c=new MapCamera(MapProjection.bounded(side));
            c.setMode(MapCamera.Mode.REGION,false);
            var sky=new PlanetAtmosphereLayer();
            var full=packet(side,0,0);
            var local=packet(12288,half-4096,-half+4096);
            sky.receive(full,c.surface(),0);
            sky.receive(local,c.surface(),5_000_000_000L);
            c.zoomTo(8192,false);
            c.lookAt(half-4096,-half+4096,false);
            var frame=sky.prepare(pose(c),local,5_000_000_000L);
            c.drag(-126,126,336,1);
            assertSame(local,sky.request(pose(c),5_100_000_000L).data());
            assertTrue(sky.uploadable(frame,pose(c),pose(c),5_100_000_000L));
            sky.uploaded(frame);
            c.zoomTo(12288,false);
            assertSame(local,sky.request(pose(c),5_200_000_000L).data());
            c.setMode(MapCamera.Mode.GLOBE,false);
            assertSame(full,sky.request(pose(c),5_300_000_000L).data());
            assertNull(sky.select(pose(c),15_000_000_000L));
        }
    }

    @Test void playableGapStillRequiresOverviewAndReturnInset() {
        var c=new MapCamera(MapProjection.bounded(262144));
        c.setMode(MapCamera.Mode.REGION,false);
        c.zoomTo(8192,false);
        var sky=new PlanetAtmosphereLayer();
        var full=packet(262144,0,0);
        var local=packet(12288,131072-4096,0);
        sky.receive(full,c.surface(),0);
        sky.receive(local,c.surface(),1);
        c.lookAt(131072-1024,2048.25,false);
        assertSame(full,sky.request(pose(c),2).data());
        c.lookAt(131072-1024,2047,false);
        assertSame(full,sky.request(pose(c),3).data());
        c.lookAt(131072-1024,1920,false);
        assertSame(local,sky.request(pose(c),4).data());
    }
}
