package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtlasPackets.PlayerMarker;
import org.realisticworldgen.fabric.AtlasPackets.View;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapAtlasReturnTests {
    private static final PlayerMarker OLD = new PlayerMarker("Alex", 0, 0);

    private static View view(int token, int level, List<PlayerMarker> players) {
        boolean first = token == 101;
        var sample = new AtlasSample(-1, -1, 72, 67, 0xff447700, 0xff992244,
                "minecraft:plains", .5f, .1f, 2, 1, 0, 0, 4, 2, 0, 0, 0);
        return new View(token, "test", 16384, 0, 63, level, false, false, first ? 12 : 29,
                first ? 40 : 64, 32, first ? 340 : 0, 0, first, players, 0, true,
                List.of(new AtlasStore.Cell(sample, 1)));
    }

    @Test void zoomBackKeepsCachedCellsButCannotRestoreAHiddenPlayerOrSpawn() {
        var cached = view(101, 4, List.of(OLD));
        var fresh = view(102, 0, List.of());
        assertTrue(new MapSurveyWindow(4, 0, 0).matches(cached, fresh));
        var preview = MapAtlasPages.withHeader(cached, fresh);
        assertSame(cached.points(), preview.points());
        assertEquals(4, preview.level());
        assertEquals(102, preview.token());
        assertEquals(29, preview.explored());
        assertEquals(64, preview.playerX());
        assertFalse(preview.spawnKnown());
        assertTrue(preview.others().isEmpty());
        assertEquals(List.of(OLD), cached.others());
    }

    @Test void unfillWhileClosedRetiresOtherLevelsAndPendingWorkButKeepsOrdinaryReuse() {
        var live=view(102,0,List.of());
        var base=view(101,1,List.of(OLD));
        // More than one compressed batch so the real validator and ground cache engage.
        var wide=base.withPoints(java.util.Collections.nCopies(513,base.points().getFirst()));
        var elsewhere=new View(101,"elsewhere",wide.side(),wide.topology(),wide.seaLevel(),2,false,false,12,
                40,32,0,0,false,List.of(),0,true,wide.points());
        var window=new MapSurveyWindow(1,0,0);
        var key=window.key(true,wide.dimension(),wide.side(),false);
        var other=new MapSurveyWindow(2,0,0).key(true,elsewhere.dimension(),elsewhere.side(),false);
        var globe=window.key(false,wide.dimension(),wide.side(),false);
        var cache=PlanetMapScreen.VIEWS;
        var slot=PlanetMapScreen.REOPEN;
        var request=new org.realisticworldgen.fabric.AtlasPackets.Request(103,0,0,1,false,false);
        var pose=MapRaster.Camera.of(new MapCamera(MapProjection.bounded(wide.side())),63,
                MapRaster.Layer.RELIEF,MapStyle.defaults(),1);
        try {
            cache.put(key,wide);
            cache.put(globe,wide);
            cache.put(other,elsewhere);
            assertTrue(window.matches(cache.get(key),live));
            var preview=MapAtlasPages.withHeader(cache.get(key),live);
            assertSame(wide.points(),preview.points());
            assertTrue(preview.others().isEmpty());
            slot.prepare(preview,wide,Runnable::run);
            var check=slot.offer(request,wide);
            assertNotNull(check);
            var ground=slot.ground(wide,pose,216);
            assertNotNull(ground);
            assertSame(ground,slot.ground(preview,pose,216));
            var late=new org.realisticworldgen.fabric.AtlasPackets.Unchanged(
                    new View(103,wide.dimension(),wide.side(),wide.topology(),63,1,false,false,29,
                            64,32,0,0,false,List.of(),0,true,List.of()),check.stamp());
            assertSame(wide.points(),slot.restore(check,late,wide).points());

            var jobs=new java.util.ArrayDeque<Runnable>();
            slot.prepare(elsewhere,jobs::add);
            PlanetMapScreen.forgetSurvey(null);
            jobs.remove().run();
            assertFalse(window.matches(cache.get(key),live));
            assertNull(MapAtlasPages.withHeader(cache.get(key),live));
            assertNull(cache.get(globe));
            assertNull(cache.get(other));
            assertNull(slot.offer(request,elsewhere));
            assertNull(slot.restore(check,late,wide));
            assertNull(slot.surface(elsewhere.dimension()));
            assertNotSame(ground,slot.ground(wide,pose,216));
        } finally {
            cache.clear();
            slot.clear();
        }
    }

    @Test void lateReplyMovesTheMarkerWithoutSwitchingTerrainAndRejectsTheOldJob() {
        var shown = view(102, 4, List.of(OLD));
        var moved = new PlayerMarker("Alex", 354, 344);
        var late = view(103, 0, List.of(moved));
        var refreshed = MapAtlasPages.withHeader(shown, late);
        assertSame(shown.points(), refreshed.points());
        assertEquals(shown.level(), refreshed.level());
        assertEquals(List.of(moved), refreshed.others());
        var pose = MapRaster.Camera.of(new MapCamera(MapProjection.bounded(16384)),
                63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        var job = new MapFramePolicy.Source(shown, pose, 3);
        var current = MapAtlasPages.raster(shown, refreshed);
        assertFalse(job.usable(new MapFramePolicy.Source(current, pose, 3), null, true));
        var heartbeat = MapAtlasPages.withHeader(refreshed, view(104, 2, List.of(moved)));
        assertSame(current, MapAtlasPages.raster(current, heartbeat));
    }

    @Test void partialOrIncompatibleHeadersCannotSupplyMarkers() {
        var shown = view(102, 4, List.of());
        var fresh = view(103, 0, List.of(OLD));
        assertNull(MapAtlasPages.withHeader(shown, fresh.withPage(0, false, List.of())));
        assertNull(MapAtlasPages.withHeader(shown.withPage(0, false, List.of()), fresh));
        for (int i = 0; i < 5; i++) {
            var other = new View(103, i == 0 ? "other" : "test", i == 1 ? 65536 : 16384, i == 2 ? 1 : 0,
                    63, 0, i == 3, i == 4, 2, 0, 0, 0, 0, false, List.of(OLD), 0, true, List.of());
            assertNull(MapAtlasPages.withHeader(shown, other));
        }
    }
}
