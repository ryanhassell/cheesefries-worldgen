package org.realisticworldgen.client;

import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class AtlasHeadingTests {
    private static final AtlasBook BOOK=AtlasBook.fit(560,310);

    private static MapRaster.Camera page(double x,double z,int span,boolean wrap) {
        var camera=new MapCamera(wrap?MapProjection.wrapped(4096):MapProjection.bounded(4096));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(x,z,false);
        camera.zoomTo(span,false);
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    private static AtlasBook.Stamp place(double[] point,double[] player,int half) {
        int x=BOOK.x()+(int)point[0],y=BOOK.y()+(int)point[1];
        if(half==13) y=Math.max(BOOK.y()+12,y-11);
        var moved=BOOK.clearHeading(x,y,half,point,player,BOOK.size());
        return moved==null?new AtlasBook.Stamp(x,y):moved;
    }

    @Test void selectedPawAndRaisedSealLeaveTheRotatedHeadingVisibleAtOpeningZoom() throws IOException {
        int[] sheet;
        try(var stream=getClass().getResourceAsStream("/assets/realistic_worldgen/textures/gui/atlas_wayfinders.png")) {
            assertNotNull(stream);
            sheet=ImageIO.read(stream).getRGB(0,0,64,16,null,0,64);
        }
        int tested=0;
        for(int span:new int[]{64,128,256,384,512}) {
            var cam=page(.5,.5,span,false);
            var point=WrappedMap.screen(BOOK.size(),cam,.5,.5);
            var player=WrappedMap.screen(BOOK.size(),cam,.5,-21.5);
            int px=BOOK.x()+(int)Math.round(player[0]),py=BOOK.y()+(int)Math.round(player[1]);
            for(int half:new int[]{11,13}) {
                var stamp=place(point,player,half);
                assertTrue(stamp.y()>py);
                if(span==384) assertEquals(py+8+half,stamp.y());
                for(int yaw=0;yaw<360;yaw+=15) {
                    double angle=Math.toRadians(yaw);
                    for(int j=-11;j<11;j++) for(int i=-11;i<11;i++) {
                        if(AtlasInk.headingInk(sheet,i,j,-Math.cos(angle),-Math.sin(angle))>>>24==0) continue;
                        tested++;
                        int x=px+i-stamp.x(),y=py+j-stamp.y();
                        assertTrue(x< -half||x>=half||y< -half||y>=half);
                    }
                }
            }
        }
        assertTrue(tested>0);
    }

    @Test void panningAcrossTheOldCutoffMovesThePawOnePixelAndKeepsItOnThePage() {
        int last=-1;
        for(int pan=100;pan<=106;pan++) {
            var cam=page(.5,.5+pan,256,false);
            var p=WrappedMap.screen(BOOK.size(),cam,.5,.5);
            var own=WrappedMap.screen(BOOK.size(),cam,.5,-11.5);
            var paw=place(p,own,11);
            assertEquals(BOOK.x()+128,paw.x());
            assertTrue(paw.y()>=BOOK.y()+11);
            if(last!=-1) assertEquals(last-1,paw.y());
            last=paw.y();
        }
    }

    @Test void acrossSeamAndNearCompassUseTheVisibleCopyAndDoNotShiftUnrelatedFinds() {
        var cam=page(-2047.5,.5,256,true);
        var p=WrappedMap.screen(BOOK.size(),cam,-2047.5,.5);
        var own=WrappedMap.screen(BOOK.size(),cam,2040.5,.5);
        assertEquals(BOOK.x()+120+19,place(p,own,11).x());
        int x=BOOK.x()+128,y=BOOK.y()+128;
        assertNull(BOOK.clearHeading(x,y,11,p,null,256));
        assertNull(BOOK.clearHeading(x,y,11,p,new double[]{128,128,0,0},256));
        assertNull(BOOK.clearHeading(x,y,11,p,new double[]{109,128,0,1},256));
        int row=BOOK.compassY()+BOOK.radius()+1;
        var near=new double[]{BOOK.compassX()-BOOK.x(),row-BOOK.y(),0,1};
        var stamp=place(near,near,11);
        assertFalse(BOOK.underCompass(stamp.x(),stamp.y()));
        assertTrue(Math.abs(stamp.y()-row)>=19||Math.abs(stamp.x()-BOOK.compassX())>=19);
    }
}
