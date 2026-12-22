package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasShoresTests {
    private static AtlasStore.Cell cell(int x,int z) {
        return new AtlasStore.Cell(new AtlasSample(x,z,66,66,0,0,"realistic_worldgen:clear_river",
                0,0,0,0,0,0,0,0,0,0,AtlasSample.RIVER),1);
    }

    private static MapRaster.Camera camera(int center,int span,int lod,boolean wrap) {
        return new MapRaster.Camera(true,0,0,1,center,center,span,4096,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),lod,wrap?MapProjection.wrapped(4096):MapProjection.bounded(4096));
    }

    @Test void coldPageIsBoundedAndConvergesToTheSameShorelines() {
        var c=camera(8,512,0,false);
        var cells=new ArrayList<AtlasStore.Cell>();
        var expected=new HashMap<Long,Long>();
        for(int z=-16;z<=16;z++) for(int x=-16;x<=16;x++) {
            cells.add(cell(x,z));
            expected.put(((long)x<<32)^(z&0xffffffffL),Long.rotateLeft(0x1818181818181818L,x+z));
        }
        cells.add(cell(17,0)); // surveyed but off the page
        var page=new MapRaster.Scene(cells,List.of());
        var work=new AtlasShores();
        Object level=new Object();
        var seen=new HashSet<Long>();
        var first=work.snapshot(level,c,cells);
        assertTrue(first.isEmpty());
        int prints=0;
        var result=first;
        for(int t=1;t<=72;t++) {
            int[] probes={0};
            boolean cold=t<=69;
            work.tick(level,c,cells,(x,z)->{
                assertTrue(++probes[0]<=16);
                long id=((long)x<<32)^(z&0xffffffffL);
                assertTrue(expected.containsKey(id));
                if(cold) assertTrue(seen.add(id));
                return expected.get(id);
            });
            if(t==69) assertEquals(1089,seen.size());
            if(work.takeRefresh()) {
                prints++;
                result=work.snapshot(level,c,cells);
            }
        }
        assertEquals(18,prints);
        assertTrue(first.isEmpty());
        assertEquals(expected,result);
        assertArrayEquals(AtlasInk.survey(512,c,page,expected),AtlasInk.survey(512,c,page,result));
    }

    @Test void missingChunksConsumeBudgetAndCannotBlockTheTail() {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int x=-8;x<=8;x++) cells.add(cell(x,0));
        var work=new AtlasShores();
        Object level=new Object();
        var c=camera(8,512,0,false);
        int[] reads={0};
        AtlasShores.Read reader=(x,z)->{
            reads[0]++;
            return x==8?5L:null;
        };
        work.tick(level,c,cells,reader);
        assertEquals(16,reads[0]);
        assertFalse(work.takeRefresh());
        work.tick(level,c,cells,reader);
        assertEquals(17,reads[0]);
        assertTrue(work.takeRefresh());
        assertEquals(Map.of(8L<<32,5L),work.snapshot(level,c,cells));
    }

    @Test void stillPageRetriesMissesAndDetectsChangesWithoutMutatingInFlightMasks() {
        var c=camera(8,128,0,false);
        var page=new MapRaster.Scene(List.of(cell(0,0)),List.of());
        var work=new AtlasShores();
        Object level=new Object();
        Long[] loaded={null};
        AtlasShores.Read reader=(x,z)->loaded[0];
        work.tick(level,c,page.points(),reader);
        assertFalse(work.takeRefresh());
        var coarse=work.snapshot(level,c,page.points());
        assertTrue(coarse.isEmpty());
        assertArrayEquals(AtlasInk.survey(128,c,page),AtlasInk.survey(128,c,page,coarse));
        loaded[0]=0x1818181818181818L;
        for(int t=0;t<20;t++) work.tick(level,c,page.points(),reader);
        assertTrue(work.takeRefresh());
        var river=work.snapshot(level,c,page.points());
        assertEquals(Map.of(0L,loaded[0]),river);
        assertThrows(UnsupportedOperationException.class,()->river.put(0L,-1L));
        for(int t=0;t<20;t++) work.tick(level,c,page.points(),reader);
        assertFalse(work.takeRefresh(),"identical bits must not repaint");
        for(Long replacement:new Long[]{0L,-1L,null}) {
            loaded[0]=replacement;
            for(int t=0;t<20;t++) work.tick(level,c,page.points(),reader);
            assertTrue(work.takeRefresh());
            assertEquals(replacement==null?Map.of():Map.of(0L,replacement),work.snapshot(level,c,page.points()));
        }
        assertEquals(Map.of(0L,0x1818181818181818L),river);
    }

    @Test void lateWaterSurvivesDiscardedPanBackToTheAcceptedPose() {
        var a=camera(8,128,0,false);
        var b=new MapRaster.Camera(true,0,0,1,9,9,128,4096,63,a.layer(),a.style(),0,a.surface());
        var cells=List.of(cell(0,0));
        var held=new MapFramePolicy.Source(cells,a,4);
        var pending=new MapFramePolicy.Source(cells,b,4);
        var work=new AtlasShores();
        Object level=new Object();
        assertTrue(work.snapshot(level,a,cells).isEmpty());
        work.uploaded();
        work.tick(level,a,cells,(x,z)->5L);
        assertFalse(work.takeRefresh(),"late arrival still inside the four-tick batch");
        assertEquals(Map.of(0L,5L),work.snapshot(level,b,cells));
        // The worker finishes B after a reversal. The exact A pose already
        // on screen wins, so the printer receives no acknowledgement for B.
        assertNotNull(MapFramePolicy.preview(b,a),"must exercise a compatible pan");
        assertFalse(pending.usable(held,held,true));
        for(int i=0;i<AtlasShores.BATCH;i++) work.tick(level,a,cells,(x,z)->5L);
        assertTrue(work.takeRefresh(),"unchanged future samples cannot rescue a lost update");
        assertEquals(Map.of(0L,5L),work.snapshot(level,a,cells));
        work.uploaded();
        for(int i=0;i<AtlasShores.RECHECK;i++) work.tick(level,a,cells,(x,z)->5L);
        assertFalse(work.takeRefresh());
    }

    @Test void acceptedPanOnlyAcknowledgesChangesInItsOwnSnapshot() {
        for(boolean edit:new boolean[]{false,true}) {
            var a=camera(8,128,0,false);
            var b=camera(8,96,0,false);
            var cells=List.of(cell(0,0));
            var work=new AtlasShores();
            Object level=new Object();
            work.snapshot(level,a,cells);
            work.uploaded();
            work.tick(level,a,cells,(x,z)->5L);
            assertEquals(Map.of(0L,5L),work.snapshot(level,b,cells));
            for(int i=0;i<AtlasShores.RECHECK;i++) work.tick(level,b,cells,(x,z)->edit?6L:5L);
            work.uploaded();
            assertEquals(edit,work.takeRefresh());
            if(edit) assertEquals(Map.of(0L,6L),work.snapshot(level,b,cells));
        }
    }

    @Test void wrapAndAccessChangesNeverScheduleBlankOrRevokedChunks() {
        var c=camera(2040,128,0,true);
        var cells=List.of(cell(-128,-128),cell(0,0),new AtlasStore.Cell(cell(127,127).sample(),0));
        var work=new AtlasShores();
        Object level=new Object();
        AtlasShores.Read forbidden=(x,z)->fail("unexpected read "+x+","+z);
        work.tick(level,c,cells,(x,z)->{
            assertEquals(-128,x);
            assertEquals(-128,z);
            return 3L;
        });
        assertEquals(Map.of(AtlasShores.key(cells.getFirst().sample()),3L),work.snapshot(level,c,cells));
        assertTrue(work.snapshot(new Object(),c,cells).isEmpty());
        var large=new ArrayList<AtlasStore.Cell>();
        for(int x=-15;x<=15;x++) large.add(cell(x,0));
        var near=camera(8,512,0,false);
        work.tick(level,near,large,(x,z)->-1L);
        work.tick(level,near,List.of(cell(0,1)),(x,z)->{
            assertEquals(0,x);
            assertEquals(1,z);
            return null;
        });
        assertTrue(work.snapshot(level,near,List.of(cell(0,1))).isEmpty());
        work.tick(level,camera(8,513,0,false),large,forbidden);
        work.tick(level,camera(8,128,1,false),large,forbidden);
        work.tick(null,near,large,forbidden);
        work.tick(level,near,List.of(),forbidden);
    }
}
