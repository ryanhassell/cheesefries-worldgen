package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasShoresTests {
    private static AtlasShores.Mask water(long bits) {return new AtlasShores.Mask(bits,0);}

    private static AtlasStore.Cell cell(int x,int z) {
        return new AtlasStore.Cell(new AtlasSample(x,z,66,66,0,0,"realistic_worldgen:clear_river",
                0,0,0,0,0,0,0,0,0,0,AtlasSample.RIVER),1);
    }

    private static MapRaster.Camera camera(int center,int span,int lod,boolean wrap) {
        return new MapRaster.Camera(true,0,0,1,center,center,span,4096,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),lod,wrap?MapProjection.wrapped(4096):MapProjection.bounded(4096));
    }

    private static List<AtlasStore.Cell> lake(int radius,boolean frozen) {
        var cells=new ArrayList<AtlasStore.Cell>();
        int flags=AtlasSample.LAKE|AtlasSample.WATER|(frozen?AtlasSample.SNOW:0);
        for(int z=-radius;z<radius;z++) for(int x=-radius;x<radius;x++)
            cells.add(new AtlasStore.Cell(new AtlasSample(x,z,80,74,0,0,"minecraft:river",
                    0,0,0,0,0,0,0,0,0,0,flags),1));
        return cells;
    }

    @Test void shortColdLakeSweepDoesNotPrintOneChunkOfAnIceFront() {
        // The first 16 readings stop at (0,-1), one chunk into a wider freeze or thaw.
        for(boolean thaw:new boolean[]{false,true}) {
            var scene=new MapRaster.Scene(lake(3,thaw),List.of());
            var page=camera(0,80,0,false);
            var work=new AtlasShores();
            var seen=new HashSet<Long>();
            AtlasShores.Read read=(x,z)->{
                assertTrue(seen.add(((long)x<<32)^(z&0xffffffffL)));
                return new AtlasShores.Mask(-1L,thaw^(x>=0&&z>=-1)?-1L:0);
            };
            var survey=AtlasInk.survey(160,page,scene);
            for(int i=1;i<=2;i++) {
                work.tick(this,page,scene.points(),read);
                assertEquals(16*i,seen.size());
                var preview=work.snapshot(this,page,scene.points()); // pan requests a frame
                assertArrayEquals(survey,AtlasInk.survey(160,page,scene,preview),"partial lake front");
                work.uploaded();
            }
            work.tick(this,page,scene.points(),read);
            assertTrue(work.takeRefresh(),"the preview must not acknowledge local detail");
            var full=work.snapshot(this,page,scene.points());
            assertEquals(36,full.size());
            assertEquals(36,seen.size());
            assertEquals(12,full.values().stream().filter(m->(m.ice()!=0)!=thaw).count());
            assertFalse(Arrays.equals(survey,AtlasInk.survey(160,page,scene,full)));
            work.uploaded();
            assertFalse(work.takeRefresh());
        }
    }

    @Test void secondSliceOfIncompleteLakeCannotDelayOrAcknowledgeTheFinalPrint() {
        var work=new AtlasShores();
        var page=camera(0,384,0,false);
        var cells=lake(4,false);
        assertTrue(work.snapshot(this,page,cells).isEmpty());
        work.uploaded();
        for(int i=1;i<=4;i++) {
            work.tick(this,page,cells,(x,z)->z==3?null:new AtlasShores.Mask(-1L,z>=-1&&x==3?-1L:0));
            if(i==2) {
                assertTrue(work.snapshot(this,page,cells).isEmpty());
                work.uploaded();
            }
            assertEquals(i==4,work.takeRefresh());
        }
        assertEquals(56,work.snapshot(this,page,cells).size(),"missing chunks must not stall publication");
    }

    @Test void firstLakeBatchKeepsRetainedDetailAndLongSweepsProgressive() {
        var page=camera(0,384,0,false);
        var cells=lake(3,false);
        var work=new AtlasShores();
        AtlasShores.Read read=(x,z)->new AtlasShores.Mask(-1L,7);
        var prior=List.of(cells.getFirst());
        work.tick(this,page,prior,read);
        var bank=work.snapshot(this,page,prior);
        work.uploaded();
        work.tick(this,page,cells,read);
        assertTrue(work.snapshot(this,page,cells).entrySet().containsAll(bank.entrySet()));
        work.clear();
        work.tick(this,page,cells,(x,z)->water(-1L));
        assertTrue(work.takeRefresh(),"matching water needs no delay");
        assertEquals(16,work.snapshot(this,page,cells).size());
        work.uploaded();
        for(int i=0;i<5;i++) {
            work.tick(this,page,cells,(x,z)->water(-1L));
            assertFalse(work.takeRefresh());
        }
        work.clear();
        var large=lake(5,true);
        work.tick(this,page,large,read);
        assertEquals(16,work.snapshot(this,page,large).size());
    }

    @Test void skipTravelPrintOnlyWhenBothMarkersMissASurveyOnlyPage() {
        var work=new AtlasShores();
        var page=camera(0,384,0,false);
        var center=new MapRaster.Marker(0,0,0,MapRaster.Marker.Shape.PLAYER,0);
        var east=new MapRaster.Marker(192,0,0,MapRaster.Marker.Shape.PLAYER,0);
        assertTrue(work.travelRefresh(384,page,center,192,0)); // release
        for(int x=196;x<=1024;x+=4) assertFalse(work.travelRefresh(384,page,east,x,0));
        assertFalse(work.travelRefresh(384,page,east,0,192));
        assertTrue(work.travelRefresh(384,page,east,0,-192)); // inclusive edge
        var seam=camera(2040,384,0,true);
        var across=new MapRaster.Marker(-2040,2040,0,MapRaster.Marker.Shape.PLAYER,0);
        assertTrue(work.travelRefresh(384,seam,center,-2040,2040));
        assertTrue(work.travelRefresh(384,seam,across,0,0));
        assertFalse(work.travelRefresh(384,seam,center,-100,0));

        var cells=List.of(cell(0,0));
        work.tick(this,page,cells,(x,z)->water(7));
        work.snapshot(this,page,cells);
        work.uploaded();
        assertTrue(work.travelRefresh(384,page,east,300,0));
        for(int i=0;i<AtlasShores.RECHECK;i++) work.tick(this,page,cells,(x,z)->null);
        assertTrue(work.travelRefresh(384,page,east,300,0)); // last unload
        work.snapshot(this,page,cells);
        assertTrue(work.travelRefresh(384,page,east,300,0)); // unconfirmed print
        work.uploaded();
        assertFalse(work.travelRefresh(384,page,east,300,0));
    }

    @Test void reusedSurveyStillGroupsTheFirstArrivingBank() {
        var work=new AtlasShores();
        var page=camera(0,384,0,false);
        var east=new MapRaster.Marker(200,0,0,MapRaster.Marker.Shape.PLAYER,0);
        var cells=List.of(cell(0,0));
        work.snapshot(this,page,cells);
        work.uploaded();
        for(int i=0;i<AtlasShores.RECHECK;i++) work.tick(this,page,cells,(x,z)->null);
        assertFalse(work.travelRefresh(384,page,east,220,0));
        for(int i=1;i<=AtlasShores.BATCH;i++) {
            work.tick(this,page,cells,(x,z)->water(7));
            assertEquals(i==AtlasShores.BATCH,work.takeRefresh());
        }
    }

    @Test void denseDiagonalPanRetainsQueueOrderAndImmutableWorkerPages() {
        // All packed (x,x) keys have the same Long.hashCode, including zero.
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int x=-16;x<=24;x++) cells.add(cell(x,x));
        var work=new AtlasShores();
        var seen=new ArrayList<Integer>();
        AtlasShores.Read read=(x,z)->{
            assertEquals(x,z);
            seen.add(x);
            return x==0?new AtlasShores.Mask(-1L,-1L):water(x);
        };
        var first=camera(8,512,0,false);
        work.tick(this,first,cells,read);
        var old=work.snapshot(this,first,cells);
        assertEquals(16,old.size());
        var next=camera(136,512,0,false);
        for(int i=0;i<3;i++) work.tick(this,next,cells,read);
        var page=work.snapshot(this,next,cells);
        var order=new ArrayList<Integer>();
        for(int x=-16;x<=16;x++) order.add(x);
        for(int x=-8;x<0;x++) order.add(x); // retained tail precedes new arrivals
        for(int x=17;x<=24;x++) order.add(x);
        assertEquals(order,seen);
        assertSame(page,work.snapshot(this,next,cells));
        assertThrows(UnsupportedOperationException.class,()->page.entrySet().iterator().next().setValue(water(0)));
        work.clear();
        assertEquals(33,page.size());
        for(int x=-16;x<=24;x++) {
            long id=((long)x<<32)^(x&0xffffffffL);
            assertEquals(x<0?water(x):null,old.get(id));
            assertEquals(x < -8?null:x==0?new AtlasShores.Mask(-1L,-1L):water(x),page.get(id));
        }
    }


    @Test void movingWithinTheSameShoreWindowDoesNotRevisitTheSurvey() {
        var page=new AbstractList<AtlasStore.Cell>() {
            final List<AtlasStore.Cell> cells=new ArrayList<>();
            int reads;
            public int size() {return cells.size();}
            public AtlasStore.Cell get(int i) {reads++;return cells.get(i);}
        };
        for(int z=-32;z<32;z++) for(int x=-32;x<32;x++) page.cells.add(cell(x,z));
        var work=new AtlasShores();
        var world=new Object();
        var a=camera(8,512,0,true);
        var b=camera(10,508,0,true);
        var read=(AtlasShores.Read)(x,z)->water(1L);
        for(int i=0;i<69;i++) work.tick(world,a,page,read);
        var first=work.snapshot(world,a,page);
        assertEquals(1089,first.size());
        page.reads=0;
        work.tick(world,b,page,read);
        var next=work.snapshot(world,b,page);
        assertEquals(0,page.reads);
        assertSame(first,next);
        // Centre 16 admits the touching column and row, then 17 evicts the opposite edges.
        work.snapshot(world,camera(16,512,0,true),page);
        assertTrue(page.reads>0);
        var moved=work.snapshot(world,camera(17,512,0,true),page);
        assertEquals(32*32,moved.size());
        assertEquals(1089,first.size());
    }

    @Test void wrappedEdgeAndSurveyReplacementInvalidateOnlyTheAffectedMasks() {
        var work=new AtlasShores();
        var world=new Object();
        var cells=List.of(cell(127,127),cell(-124,-124));
        var inside=camera(1984,128,0,true);
        var edge=camera(1984,256,0,true);
        work.tick(world,inside,cells,(x,z)->water(1L));
        var first=work.snapshot(world,inside,cells);
        assertEquals(1,first.size());
        work.tick(world,edge,cells,(x,z)->water(1L));
        var both=work.snapshot(world,edge,cells);
        assertEquals(2,both.size());
        assertEquals(first,work.snapshot(world,edge,List.of(cells.getFirst())));
        assertEquals(2,both.size());
        assertTrue(work.snapshot(new Object(),edge,cells).isEmpty());
    }

    @Test void coldPageIsBoundedAndConvergesToTheSameShorelines() {
        var c=camera(8,512,0,false);
        var cells=new ArrayList<AtlasStore.Cell>();
        var expected=new HashMap<Long,AtlasShores.Mask>();
        for(int z=-16;z<=16;z++) for(int x=-16;x<=16;x++) {
            cells.add(cell(x,z));
            expected.put(((long)x<<32)^(z&0xffffffffL),water(Long.rotateLeft(0x1818181818181818L,x+z)));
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
            return x==8?water(5L):null;
        };
        work.tick(level,c,cells,reader);
        assertEquals(16,reads[0]);
        assertFalse(work.takeRefresh());
        work.tick(level,c,cells,reader);
        assertEquals(17,reads[0]);
        assertTrue(work.takeRefresh());
        assertEquals(Map.of(8L<<32,water(5L)),work.snapshot(level,c,cells));
    }

    @Test void stillPageRetriesMissesAndDetectsChangesWithoutMutatingInFlightMasks() {
        var c=camera(8,128,0,false);
        var page=new MapRaster.Scene(List.of(cell(0,0)),List.of());
        var work=new AtlasShores();
        Object level=new Object();
        AtlasShores.Mask[] loaded={null};
        AtlasShores.Read reader=(x,z)->loaded[0];
        work.tick(level,c,page.points(),reader);
        assertFalse(work.takeRefresh());
        var coarse=work.snapshot(level,c,page.points());
        assertTrue(coarse.isEmpty());
        assertArrayEquals(AtlasInk.survey(128,c,page),AtlasInk.survey(128,c,page,coarse));
        loaded[0]=water(0x1818181818181818L);
        for(int t=0;t<20;t++) work.tick(level,c,page.points(),reader);
        assertTrue(work.takeRefresh());
        var river=work.snapshot(level,c,page.points());
        assertEquals(Map.of(0L,loaded[0]),river);
        assertThrows(UnsupportedOperationException.class,()->river.put(0L,water(-1L)));
        for(int t=0;t<20;t++) work.tick(level,c,page.points(),reader);
        assertFalse(work.takeRefresh(),"identical bits must not repaint");
        for(AtlasShores.Mask replacement:new AtlasShores.Mask[]{water(0L),water(-1L),null}) {
            loaded[0]=replacement;
            for(int t=0;t<20;t++) work.tick(level,c,page.points(),reader);
            assertTrue(work.takeRefresh());
            assertEquals(replacement==null?Map.of():Map.of(0L,replacement),work.snapshot(level,c,page.points()));
        }
        assertEquals(Map.of(0L,water(0x1818181818181818L)),river);
    }

    @Test void freezingAndThawingRefreshAnUnchangedWaterFootprint() {
        var c=camera(8,128,0,false);
        var cells=List.of(cell(0,0));
        var work=new AtlasShores();
        var world=new Object();
        for(var mask:List.of(water(-1L),new AtlasShores.Mask(-1L,0xffL),water(-1L))) {
            for(int t=0;t<AtlasShores.RECHECK;t++) work.tick(world,c,cells,(x,z)->mask);
            assertTrue(work.takeRefresh());
            assertEquals(mask,work.snapshot(world,c,cells).get(0L));
            work.uploaded();
        }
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
        work.tick(level,a,cells,(x,z)->water(5L));
        assertFalse(work.takeRefresh(),"late arrival still inside the four-tick batch");
        assertEquals(Map.of(0L,water(5L)),work.snapshot(level,b,cells));
        // The worker finishes B after a reversal. The exact A pose already
        // on screen wins, so the printer receives no acknowledgement for B.
        assertNotNull(MapFramePolicy.preview(b,a),"must exercise a compatible pan");
        assertFalse(pending.usable(held,held,true));
        for(int i=0;i<AtlasShores.BATCH;i++) work.tick(level,a,cells,(x,z)->water(5L));
        assertTrue(work.takeRefresh(),"unchanged future samples cannot rescue a lost update");
        assertEquals(Map.of(0L,water(5L)),work.snapshot(level,a,cells));
        work.uploaded();
        for(int i=0;i<AtlasShores.RECHECK;i++) work.tick(level,a,cells,(x,z)->water(5L));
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
            work.tick(level,a,cells,(x,z)->water(5L));
            assertEquals(Map.of(0L,water(5L)),work.snapshot(level,b,cells));
            for(int i=0;i<AtlasShores.RECHECK;i++) work.tick(level,b,cells,(x,z)->water(edit?6L:5L));
            work.uploaded();
            assertEquals(edit,work.takeRefresh());
            if(edit) assertEquals(Map.of(0L,water(6L)),work.snapshot(level,b,cells));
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
            return water(3L);
        });
        assertEquals(Map.of(AtlasShores.key(cells.getFirst().sample()),water(3L)),work.snapshot(level,c,cells));
        assertTrue(work.snapshot(new Object(),c,cells).isEmpty());
        var large=new ArrayList<AtlasStore.Cell>();
        for(int x=-15;x<=15;x++) large.add(cell(x,0));
        var near=camera(8,512,0,false);
        work.tick(level,near,large,(x,z)->water(-1L));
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

    @Test void aDryPageNeedsOnlyOneLocalPrintUntilWaterActuallyChanges() {
        var work=new AtlasShores();
        var level=new Object();
        var c=camera(8,384,0,false);
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-12;z<=12;z++) for(int x=-12;x<=12;x++) {
            cells.add(new AtlasStore.Cell(new AtlasSample(x,z,66,66,0,0,"minecraft:plains",
                    0,0,0,0,0,0,0,0,0,0,0),1));
        }
        var scene=new MapRaster.Scene(cells,List.of());
        work.snapshot(level,c,cells);
        work.uploaded();
        int prints=0;
        Map<Long,AtlasShores.Mask> first=Map.of();
        for(int t=1;t<=80;t++) {
            work.tick(level,c,cells,(x,z)->water(0L));
            if(work.takeRefresh()) {
                prints++;
                first=work.snapshot(level,c,cells);
                work.uploaded();
            }
        }
        assertEquals(1,prints);
        var all=work.snapshot(level,c,cells);
        assertEquals(625,all.size());
        assertArrayEquals(AtlasInk.survey(384,c,scene,first),AtlasInk.survey(384,c,scene,all));
        for(int t=1;t<=40;t++) work.tick(level,c,cells,(x,z)->water(x==0&&z==0?1L:0L));
        assertTrue(work.takeRefresh());
        assertEquals(water(1L),work.snapshot(level,c,cells).get(0L));
    }

    @Test void matchingWaterAndIceNeedOnlyTheFirstLocalPrintOnAnOpeningPage() {
        var c=camera(8,384,0,true);
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-12;z<=12;z++) for(int x=-12;x<=12;x++) {
            if(x<0) cells.add(cell(x,z));
            else cells.add(new AtlasStore.Cell(new AtlasSample(x,z,66,66,0,0,
                    x==0?"realistic_worldgen:ice_shelf":"minecraft:frozen_ocean",
                    0,0,0,0,0,0,0,0,0,0,AtlasSample.WATER|AtlasSample.SNOW),1));
        }
        var world=new Object();
        var work=new AtlasShores();
        var scene=new MapRaster.Scene(cells,List.of());
        work.snapshot(world,c,cells);
        work.uploaded();
        var ice=new AtlasShores.Mask(-1L,-1L);
        Map<Long,AtlasShores.Mask> first=Map.of();
        int prints=0;
        for(int tick=1;tick<=44;tick++) {
            work.tick(world,c,cells,(x,z)->x<0?water(-1L):ice);
            if(work.takeRefresh()) {
                prints++;
                first=work.snapshot(world,c,cells);
                work.uploaded();
            }
        }
        assertEquals(1,prints,"unchanged full water or ice must not keep reprinting the page");
        assertEquals(64,first.size());
        var all=work.snapshot(world,c,cells);
        assertEquals(625,all.size());
        assertArrayEquals(AtlasInk.survey(384,c,scene,first),AtlasInk.survey(384,c,scene,all));
    }

    @Test void arrivalAndUnloadUseTheCurrentSurveyWithoutLosingChanges() {
        var c=camera(8,128,0,false);
        var world=new Object();
        var work=new AtlasShores();
        var cells=List.of(cell(0,0),cell(1,0));
        var anchor=water(7L);
        var open=water(-1L);
        var ice=new AtlasShores.Mask(-1L,-1L);
        class Reader implements AtlasShores.Read {
            AtlasShores.Mask first=anchor,second;
            public AtlasShores.Mask water(int x,int z) {return x==0?first:second;}
            void update(List<AtlasStore.Cell> page,AtlasShores.Mask next,boolean repaint) {
                second=next;
                for(int i=0;i<AtlasShores.RECHECK;i++) work.tick(world,c,page,this);
                assertEquals(repaint,work.takeRefresh());
                if(repaint) {
                    work.snapshot(world,c,page);
                    work.uploaded();
                }
            }
        }
        var reader=new Reader();
        reader.update(cells,null,true);
        reader.update(cells,open,false);
        reader.update(cells,null,false);
        reader.update(cells,water(3L),true);
        reader.update(cells,null,true);
        reader.update(cells,ice,true);
        reader.update(cells,open,true);
        var frozen=List.of(cell(0,0),new AtlasStore.Cell(new AtlasSample(1,0,66,66,0,0,"minecraft:frozen_river",
                0,0,0,0,0,0,0,0,0,0,AtlasSample.RIVER|AtlasSample.SNOW),1));
        work.snapshot(world,c,frozen);
        work.uploaded();
        reader.update(frozen,null,true);
        reader.update(frozen,ice,false);
        reader.update(frozen,null,false);
        reader.first=null;
        reader.update(frozen,null,true);
        assertTrue(work.snapshot(world,c,frozen).isEmpty());
    }

    @Test void skippedWaterBatchDoesNotSplitTheNextPartialShorePrint() {
        var c=camera(8,384,0,false);
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-4;z<=4;z++) for(int x=-8;x<=8;x++) cells.add(cell(x,z));
        var world=new Object();
        var work=new AtlasShores();
        work.snapshot(world,c,cells);
        work.uploaded();
        var prints=new ArrayList<Integer>();
        // The last row begins at index 136, in the ninth tick. Preserve the original
        // tick-12 update for that whole bank even though tick 8 needs no worker job.
        for(int t=1;t<=16;t++) {
            work.tick(world,c,cells,(x,z)->water(z==4?3L:-1L));
            if(work.takeRefresh()) {
                prints.add(t);
                var sheet=work.snapshot(world,c,cells);
                if(t==12) assertEquals(17,sheet.values().stream().filter(m->m.wet()==3L).count());
                work.uploaded();
            }
        }
        assertEquals(List.of(4,12),prints);
    }
}
