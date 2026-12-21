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
