package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.*;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.MapLevels;
import org.realisticworldgen.client.clouds.source.AtmosphereCloudSource;
import org.realisticworldgen.client.clouds.style.a.StyleATileMesher;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CloudSessionTests {
    private static final String WORLD = "minecraft:overworld";
    private static final SceneSnapshot.View VIEW =
            new SceneSnapshot.View(384, 90, 384, 10, 6000, 1024, 1024, null, null, null);

    private record Feed(long server, String dimension, int level) implements AtmosphereCloudSource.Feed {
        public long sourceId() { return CloudSources.atmosphereSourceId(server, dimension, level); }
        public long geometrySeed() { return CloudSources.atmosphereGeometrySeed(server, dimension); }
        public boolean ready() { return true; }
        public double tick() { return 1234; }
        public double driftX() { return 0; }
        public double driftZ() { return 0; }
        public void cells(double x, double z, double range, List<CellView> out) {}
        public void steering(double x, double z, double[] out) { out[0] = out[1] = 0; }
        public boolean nearExtent(double[] out) { return false; }
        public boolean farAt(double x, double z, double[] out) { return false; }
        public boolean sample(double x, double y, double z, double groundY, WeatherSample out) {
            out.cloudMid = .54f;
            out.midBaseY = 320;
            out.midTopY = 360;
            return true;
        }
    }

    private static AtmosphereCloudSource source(int level) {
        return new AtmosphereCloudSource(new Feed(12345, WORLD, level));
    }

    private static int[] tile(CloudMap map, CloudSource sky) {
        var key = SkyTileGrid.tileOf(CloudSource.GROUP_MID, 384, 384);
        var snap = SceneSnapshot.capture(sky, VIEW, List.of(key), GroundSnapshot.EMPTY, List.of());
        assertEquals(sky.geometrySeed(), snap.asSource(key.group()).geometrySeed());
        new StyleATileMesher(null, map).build(new CloudWorker.Job(CloudWorker.Kind.MAP, 1, null, null,
                0, false, VIEW.gameTick(), 1, snap));
        assertEquals(sky.sourceId(), map.sourceId());
        assertEquals(sky.geometrySeed(), map.geometrySeed());
        return map.copyTile(key.group(), 0, key.tx(), key.tz()).wordsCopy();
    }

    @Test void sameWeatherAcrossSessionsKeepsTheDeckButDropsAllHistory() {
        var a = source(12);
        var b = source(99);
        assertNotEquals(a.sourceId(), b.sourceId());
        assertEquals(a.geometrySeed(), b.geometrySeed());
        assertNotEquals(a.geometrySeed(), new AtmosphereCloudSource(new Feed(12345, "planet:other", 12)).geometrySeed());
        assertNotEquals(a.geometrySeed(), new AtmosphereCloudSource(new Feed(12345L + (1L << 37), WORLD, 12)).geometrySeed());
        var map = new CloudMap(0, 0, 0);
        int[] first = tile(map, a);
        assertTrue(Arrays.stream(first).anyMatch(MapLevels::isOn));
        assertTrue(map.tileStateCount() > 0);
        assertFalse(map.ensureSource(a.sourceId(), a.geometrySeed()));
        assertTrue(map.tileStateCount() > 0);
        assertTrue(map.ensureSource(b.sourceId(), b.geometrySeed()));
        assertEquals(0, map.tileStateCount());
        assertArrayEquals(first, tile(map, b));
        assertFalse(Arrays.equals(first, tile(map, new AtmosphereCloudSource(new Feed(23456, WORLD, 12)))));
    }

    @Test void completedOldJobCannotPublishAfterSameWeatherReconnect() {
        var pending = new ArrayDeque<Runnable>();
        var a = source(12);
        var b = source(99);
        try (var worker = new CloudWorker<Long>(job -> job.snapshot().sourceId(), pending::addLast)) {
            worker.cycle(a, VIEW, GroundSnapshot.EMPTY);
            pending.removeFirst().run();
            worker.cycle(b, VIEW, GroundSnapshot.EMPTY);
            assertEquals(0, worker.drain(null));
            assertTrue(worker.stale() > 0);
            pending.removeFirst().run();
            assertTrue(worker.drain(result -> assertEquals(b.sourceId(), result.output().longValue())) > 0);
        }
    }
}
