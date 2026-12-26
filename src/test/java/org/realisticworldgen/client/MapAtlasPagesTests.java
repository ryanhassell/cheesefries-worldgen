package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.fabric.AtlasPackets;
import org.realisticworldgen.fabric.AtlasPackets.View;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapAtlasPagesTests {
    private final MapAtlasPages pages=new MapAtlasPages();

    private static AtlasStore.Cell cell(int index) {
        return new AtlasStore.Cell(new AtlasSample(index%64-32,index/64-32,70,68,0xff659643,0xff578734,
                "minecraft:plains",.5f,.4f,0,0,0,1,2,0,0,0,0),1);
    }

    private static View view(List<AtlasStore.Cell> cells) {
        int page=Math.max(0,(cells.size()-1)/AtlasPackets.PAGE_POINTS);
        return new View(12,"minecraft:overworld",16384,0,63,0,false,false,4096,
                10,5,5,8,true,List.of(),page,true,cells);
    }

    private View refresh(View old,View next) {
        pages.begin(old);
        for(var c:next.points()) pages.add(c.sample(),c.explored());
        int start=next.page()*AtlasPackets.PAGE_POINTS;
        return pages.finish(old,next.withPoints(next.points().subList(start,next.points().size())));
    }

    @Test void discardedDisconnectReleasesBothSurveyAndPendingSkyOnTheClientThread() throws InterruptedException {
        class Loop extends net.minecraft.util.thread.ReentrantBlockableEventLoop<Runnable> {
            final Thread owner=Thread.currentThread();
            Loop() {super("atlas-exit",false);}
            public Thread getRunningThread() {return owner;}
            public Runnable wrapRunnable(Runnable r) {return r;}
            protected boolean shouldRun(Runnable r) {return true;}
            void disconnect() {dropAllTasks();runAllTasks();}
        }
        var loop=new Loop();
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<513;i++) cells.add(cell(i));
        var jobs=new java.util.ArrayDeque<Runnable>();
        var store=org.realisticworldgen.client.clouds.CloudStyleRouter.store();
        double speed=org.realisticworldgen.planet.atmosphere.AtmosMotion.scale();
        try {
            for(boolean incomingIntegratedServer:new boolean[]{false,true}) {
                var page=view(cells);
                PlanetMapScreen.VIEWS.put("same",page);
                PlanetMapScreen.REOPEN.prepare(page,jobs::add);
                store.offer(new org.realisticworldgen.client.clouds.gpu.PackedTile(3,null,null,0,0,0,1,1,1));
                QuakeShake.start(new org.realisticworldgen.fabric.VolcanoQuakePayload.Quake(20,1));
                Thread.ofPlatform().start(()->loop.execute(()->PlanetClient.clearSession(true))).join();
                assertEquals(1,loop.getPendingTasksCount());
                loop.disconnect();
                assertSame(page,PlanetMapScreen.VIEWS.get("same"));
                assertEquals(1,store.pending());
                assertTrue(QuakeShake.running());

                org.realisticworldgen.planet.atmosphere.AtmosMotion.setPercent(155);
                PlanetClient.clearSession(!incomingIntegratedServer);
                jobs.remove().run();
                assertEquals(0,PlanetMapScreen.cachedViews());
                assertNull(PlanetMapScreen.REOPEN.surface(page.dimension()));
                assertEquals(0,store.pending());
                assertFalse(QuakeShake.running());
                assertEquals(org.realisticworldgen.planet.atmosphere.AtmosMotion.fromPercent(incomingIntegratedServer
                        ?155:org.realisticworldgen.planet.atmosphere.AtmosMotion.DEFAULT_PERCENT),
                        org.realisticworldgen.planet.atmosphere.AtmosMotion.scale());
            }
        } finally {
            PlanetClient.clearSession(false);
            org.realisticworldgen.planet.atmosphere.AtmosMotion.set(speed);
        }
    }

    @Test void joinRetiresCachedPagesAndGeometryEvenIfDisconnectIsStillQueued() {
        var rows=new ArrayList<AtlasStore.Cell>();
        for(int i=0;i<513;i++) rows.add(cell(i));
        var old=view(rows);
        var live=view(List.of());
        var window=new MapSurveyWindow(0,0,0);
        var key=window.key(true,old.dimension(),old.side(),false);
        var jobs=new java.util.ArrayDeque<Runnable>();
        PlanetClient.clearMapSession();
        try {
            PlanetMapScreen.VIEWS.put(key,old);
            PlanetMapScreen.REOPEN.prepare(old,jobs::add);
            // Same dimension, permissions and origin cannot prove that the
            // new connection has explored the old page.
            assertTrue(window.matches(PlanetMapScreen.VIEWS.get(key),live));
            assertNotNull(PlanetMapScreen.REOPEN.surface(live.dimension()));
            PlanetClient.clearMapSession();
            jobs.remove().run();
            assertNull(PlanetMapScreen.REOPEN.surface(live.dimension()));
            assertFalse(window.matches(PlanetMapScreen.VIEWS.get(key),live));
            assertNull(PlanetMapScreen.REOPEN.offer(new AtlasPackets.Request(9,0,0,0,false,false),old));
        } finally {
            PlanetClient.clearMapSession();
        }
    }

    @Test void identicalHeartbeatPreservesEvenTheLastCellOfAFullAtlasAndAnyInFlightSource() {
        List<AtlasStore.Cell> a=new ArrayList<>(),b=new ArrayList<>();
        for(int i=0;i<AtlasStore.MAX_POINTS;i++) {a.add(cell(i));b.add(cell(i));}
        var original=view(a);
        assertSame(original,refresh(original,view(b)));
        assertEquals(AtlasStore.MAX_POINTS,original.points().size());
        var tail=b.getLast();
        b.set(b.size()-1,new AtlasStore.Cell(tail.sample().withBiomeColor(0xff123456),1));
        assertEquals(view(b),refresh(original,view(b)));
        assertEquals(tail,original.points().getLast());
        assertSame(original,refresh(original,view(a)));
    }

    @Test void orderLengthAndExplorationAlwaysMatter() {
        var old=view(List.of(cell(0),cell(1)));
        for(var cells:List.of(List.of(cell(1),cell(0)),List.of(cell(0)),List.of(cell(0),cell(1),cell(2)),
                List.of(cell(0),new AtlasStore.Cell(cell(1).sample(),2)))) {
            assertEquals(view(cells),refresh(old,view(cells)));
        }
        var empty=view(List.of());
        assertSame(empty,refresh(empty,empty));
        assertEquals(empty,refresh(old,empty));
        assertEquals(old,refresh(empty,old));
    }

    @Test void markerAccessAndRequestChangesStayVisibleEvenWhenTheGroundIsUnchanged() {
        var old=view(List.of(cell(0)));
        for(int change=0;change<6;change++) {
            var next=new View(change==0?13:12,"minecraft:overworld",16384,0,63,0,change==1,change==2,4096,
                    change==3?11:10,5,5,8,change!=4,
                    change==5?List.of(new AtlasPackets.PlayerMarker("Alex",9,8)):List.of(),0,true,old.points());
            assertNotEquals(old,next);
            assertEquals(next,refresh(old,next));
        }
    }

    @Test void restartingOrChangingViewsCannotCommitThePreviousCandidate() {
        var old=view(List.of(cell(1)));
        pages.begin(old);
        pages.add(cell(2).sample(),1);
        pages.begin(old);
        assertEquals(0,pages.size());
        pages.add(cell(1).sample(),1);
        var complete=pages.finish(view(List.of(cell(3))),old);
        assertNotSame(old,complete);
        assertEquals(old,complete);
    }

    @Test void metadataUpdatesKeepTheLiveHeaderAndReuseTheTerrainSource() {
        var first=view(List.of(cell(0),cell(1)));
        var next=new View(23,first.dimension(),16384,0,63,0,false,false,5000,
                -12,25,5,8,true,List.of(),0,true,List.of(cell(0),cell(1)));
        var actual=refresh(first,next);
        assertEquals(next,actual);
        assertSame(first.points(),actual.points());
        assertSame(first,MapAtlasPages.raster(first,actual));

        var changed=refresh(actual,next.withPoints(List.of(cell(0),cell(2))));
        assertSame(changed,MapAtlasPages.raster(first,changed));
        var smaller=refresh(actual,next.withPoints(List.of(cell(0))));
        assertSame(smaller,MapAtlasPages.raster(first,smaller));
    }

    @Test void cacheOnReopenSuppliesOnlyVerifiedCellsAndNeverOldHeaders() {
        var cached=view(List.of(cell(0),cell(1)));
        var next=new View(100,cached.dimension(),16384,0,63,0,false,false,40,
                65,12,0,0,false,List.of(),0,true,List.of(cell(0),cell(1)));
        pages.begin(MapAtlasPages.comparison(cached,next));
        for(var c:next.points()) pages.add(c.sample(),c.explored());
        var result=pages.finish(null,next);
        assertEquals(next,result);
        assertSame(cached.points(),result.points());

        pages.begin(MapAtlasPages.comparison(cached,next));
        pages.add(cell(0).sample(),1);
        var truncated=pages.finish(null,next.withPoints(List.of(cell(0))));
        assertEquals(List.of(cell(0)),truncated.points());
        assertFalse(truncated.spawnKnown());
    }

    @Test void markerChangesAccessAndLodInvalidateTheSourceEvenWithSharedPoints() {
        var first=view(List.of(cell(0)));
        for(int i=0;i<9;i++) {
            var updated=new View(12,i==0?"minecraft:the_nether":first.dimension(),16384,i==1?1:0,
                    i==2?64:63,i==3?1:0,i==4,i==5,4096,10,5,i==6?7:5,8,i!=7,
                    i==8?List.of(new AtlasPackets.PlayerMarker("Sam",10,11)):List.of(),0,true,first.points());
            assertSame(updated,MapAtlasPages.raster(first,updated));
            if(i<6&&i!=2) assertNull(MapAtlasPages.comparison(first,updated));
        }
    }

    @Test void rapidReopenWaitsOutThrottleAndThenSendsBeforeNormalRefresh() {
        var gate=new MapAtlasPages.RequestGate();
        assertTrue(gate.ready(0,true));
        gate.sent(0);
        assertFalse(gate.ready(100_000_000L,true));
        assertTrue(gate.ready(350_000_000L,true));
        gate.sent(350_000_000L);
        assertFalse(gate.ready(700_000_000L,false));
        assertTrue(gate.ready(700_000_000L,true));
        assertFalse(gate.ready(5_000_000_000L,false));
        assertTrue(gate.ready(5_350_000_000L,false));
    }

    @Test void pocketCanKeepDecodedCellsAndStillRejectStaleContent() {
        var original=cell(0);
        var last=view(List.of(original));
        pages.begin(null);
        pages.add(original);
        var shown=pages.finish(null,last);
        assertSame(original,shown.points().getFirst());
        pages.begin(shown);
        pages.add(cell(0));
        assertSame(shown,pages.finish(shown,last));
        var changed=cell(1);
        pages.begin(shown);
        pages.add(changed);
        assertSame(changed,pages.finish(shown,view(List.of(changed))).points().getFirst());
    }
}
