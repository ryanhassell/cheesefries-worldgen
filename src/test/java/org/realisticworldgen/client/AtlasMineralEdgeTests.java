package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import static org.junit.jupiter.api.Assertions.*;

class AtlasMineralEdgeTests {
    private static MapRaster.Camera page(int size,boolean wrap,int x,int z) {
        var c=new MapCamera(wrap?MapProjection.wrapped(4096):MapProjection.bounded(4096));
        c.setMode(MapCamera.Mode.REGION,false);
        c.lookAt(x,z,false);
        c.zoomTo(size,false);
        return MapRaster.Camera.of(c,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    @Test void panAcrossBothMarginsKeepsEveryVisibleAnchorAndNoOutsideImage() {
        for(var book:new AtlasBook[]{AtlasBook.fit(320,240),AtlasBook.fit(560,310),AtlasBook.fit(1110,700)}) {
            int size=book.size();
            for(boolean wrap:new boolean[]{false,true}) {
                int center=wrap?2040:0;
                var cam=page(size,wrap,center,0);
                for(int col=-1;col<=size;col++) {
                    int x=Math.floorMod(center-size/2+col+2048,4096)-2048;
                    var p=WrappedMap.screen(size,cam,x+.5,.5);
                    var stamp=AtlasMinerals.seat(book,p);
                    if(col<0||col>=size) {
                        assertNull(stamp);
                        continue;
                    }
                    assertNotNull(stamp,"visible column "+col);
                    assertEquals(book.x()+Math.clamp(col,12,size-12),stamp.x());
                    assertEquals(book.y()+size/2-11,stamp.y());
                    assertTrue(stamp.x()-12>=book.x()&&stamp.x()+12<=book.x()+size);
                }
            }
        }
    }

    @Test void raisedSealFitsAtTheTopAndTheCompassStillOwnsItsCorner() {
        var book=AtlasBook.fit(320,240);
        int size=book.size();
        var cam=page(size,false,0,0);
        var first=WrappedMap.screen(size,cam,-size/2+.5,-size/2+.5);
        var seal=AtlasMinerals.seat(book,first);
        assertEquals(book.x(),seal.x()-12);
        assertEquals(book.y(),seal.y()-13);
        var last=WrappedMap.screen(size,cam,size/2-.5,size/2-.5);
        var lower=AtlasMinerals.seat(book,last);
        assertEquals(book.x()+size,lower.x()+12);
        assertEquals(book.y()+size,lower.y()+12);
        var compass=WrappedMap.screen(size,cam,size/2-.5,book.compassY()-book.y()-size/2+11.5);
        assertNull(AtlasMinerals.seat(book,compass));
        assertNull(AtlasMinerals.seat(book,WrappedMap.screen(size,cam,.5,-size/2-.5)));
    }
}
