package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.fabric.AtlasPackets;

import static org.junit.jupiter.api.Assertions.*;

class MapBoundedZoomTests {
    private static MapCamera flat(double x, double z, double span) {
        var c=new MapCamera(MapProjection.bounded(16384));
        c.setMode(MapCamera.Mode.REGION,false);
        c.lookAt(x,z,false);
        c.zoomTo(span,false);
        return c;
    }

    private static AtlasPackets.View page(int topology,int level,boolean last,boolean shared,boolean debug) {
        return new AtlasPackets.View(1,"test",16384,topology,63,level,debug,shared,4096,
                0,0,0,0,false,List.of(),0,last,List.of());
    }

    @Test void easedDiagonalDragAdoptsTheCachedSurveyOnTheFirstUncoveredTick() {
        var c=flat(0,0,7200);
        var fine=page(0,3,true,false,false);
        var wide=page(0,4,true,false,false);
        var shown=fine;
        int swaps=0;
        for(int tick=0;tick<35;tick++) {
            if(tick<15) c.zoomAt(-.2,1,.5,.5,true);
            for(int i=0;i<3;i++) {
                if(tick<15) c.drag(-1,.5,1024,1);
                c.update(1./60,true);
            }
            var window=MapSurveyWindow.forCamera(c);
            if(window.expanding(c,shown)&&window.matches(wide,shown)) {
                swaps++;
                shown=wide;
            }
            assertSame(c.span()>8192?wide:fine,shown);
        }
        assertEquals(1,swaps);
    }

    @Test void fullWidthAndBoundedMarginsDoNotForceCoarserDetail() {
        var shown=page(0,0,true,false,false);
        var next=new MapSurveyWindow(1,0,0);
        assertFalse(next.expanding(flat(0,0,1024),shown));
        assertTrue(next.expanding(flat(0,0,1024.1),shown));
        for(int sx:new int[]{-1,1}) for(int sz:new int[]{-1,1}) {
            assertFalse(next.expanding(flat(sx*8100,sz*8100,1500),shown));
            assertTrue(next.expanding(flat(sx*8100,0,1500),shown));
            assertTrue(next.expanding(flat(0,sz*8100,1500),shown));
        }
    }

    @Test void invalidOrIncompleteSurveysStillCannotReplaceTheShownView() {
        var c=flat(0,0,1500);
        var shown=page(0,0,true,false,false);
        var next=MapSurveyWindow.forCamera(c);
        assertTrue(next.expanding(c,shown));
        assertFalse(next.matches(null,shown));
        assertFalse(next.matches(page(0,1,false,false,false),shown));
        assertFalse(next.matches(page(0,1,true,true,false),shown));
        assertFalse(next.matches(page(0,1,true,false,true),shown));
        assertFalse(next.matches(page(1,1,true,false,false),shown));
        assertFalse(next.expanding(c,page(2,0,true,false,false)));
        assertFalse(next.expanding(c,page(0,1,true,false,false)));
        c.toggleView(false);
        assertFalse(next.expanding(c,shown));
    }
}
