package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.CellRec;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.SysRec;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapSamplingTests {
    private static WeatherFrame front(Topology topology) {
        int n = 64;
        AtmosGrid grid = new AtmosGrid(1, n, 1024, 1, 65536, topology);
        AtmosDiagnostics d = new AtmosDiagnostics(n * n);
        for (int i = 0; i < d.count; i++) {
            if (i % n >= n / 2) {
                d.cloudLow[i] = 1;
                d.precip[i] = .04f;
                d.rainFrac[i] = 1;
            }
            if (i / n >= n / 2) d.cloudHigh[i] = 1;
        }
        return FrameQuantizer.build(new AtmosState(2, 100, d.count), d, grid, 1, 0, 0, 0);
    }

    private static State view(WeatherFrame f, int x, int z, int span) {
        return build(new Request(17, x, z, span), "test", f.tick() + 12, f);
    }

    @Test void veryLargeWorldPreservesSignedStormAndPressurePositions() {
        int side = 1048576, p = 393216;
        CellRec storm = new CellRec(1, p, -p, 3, -4, 512, 1, 0, 0, 30, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        SysRec low = new SysRec(2, -p, p, -5, 6, 5200, -30, 0, 0, 0, 0, 0);
        State packet = new State(1, "test", 0, 0, 0, 0, side, 16, new byte[16 * 16 * LAYERS],
                cells(new CellRec[]{storm}, 0, 0, side, side, false),
                systems(new SysRec[]{low}, 0, 0, side, side, false));
        assertAll(() -> assertEquals(p, packet.storm(0).x()), () -> assertEquals(-p, packet.storm(0).z()),
                () -> assertEquals(-p, packet.pressure(0).x()), () -> assertEquals(p, packet.pressure(0).z()),
                () -> assertEquals(-3.75, packet.pressure(0).hpa()), () -> assertEquals(512, packet.storm(0).radius()));
    }

    @Test void panAndZoomKeepEveryOverlappingSampleOnItsWorldCoordinate() {
        WeatherFrame frame = front(Topology.BOUNDED);
        for (int width : new int[]{64, 226, 256, 16384, 32768}) {
            State a = view(frame, 0, 0, width), b = view(frame, 1, -1, width + 1);
            assertEquals(a.span(), b.span());
            assertEquals(a.grid(), b.grid());
            assertEquals(a.centerX(), b.centerX());
            assertEquals(a.centerZ(), b.centerZ());
            assertArrayEquals(a.layers(), b.layers());
            int step = a.span() / a.grid();
            State moved = view(frame, step + 1, -step + 1, width);
            assertEquals(step, moved.centerX());
            assertEquals(-step, moved.centerZ());
            byte[] before = a.layers(), after = moved.layers();
            for (int z = 1; z < a.grid(); z++) {
                for (int x = 0; x < a.grid() - 1; x++) {
                    for (int layer = 0; layer < LAYERS; layer++)
                        assertEquals(before[((z - 1) * a.grid() + x + 1) * LAYERS + layer],
                                after[(z * a.grid() + x) * LAYERS + layer]);
                }
            }
        }
    }

    @Test void closeZoomResolvesGradientsWithoutInventingSnowFromTheDryNeighbour() {
        State packet = view(front(Topology.BOUNDED), 0, 0, 256);
        for (int x = 1; x < packet.grid(); x++) {
            assertTrue(packet.lowCloud(x, 0) > packet.lowCloud(x - 1, 0));
            assertTrue(packet.highCloud(0, x) > packet.highCloud(0, x - 1));
            assertTrue(packet.strength(x, 0) > 0);
            assertEquals(RAIN, packet.phase(x, 0));
        }
        assertTrue(packet.strength(0, 0) < packet.strength(packet.grid() - 1, 0));
    }

    @Test void closeZoomWrapsOnlyOnWrappedWorlds() {
        WeatherFrame wrapped = front(Topology.WRAPPED), bounded = front(Topology.BOUNDED);
        byte[] seam = layers(wrapped, 32768, 0, 256, 16);
        assertArrayEquals(seam, layers(wrapped, -32768, 0, 256, 16));
        assertEquals(129, Byte.toUnsignedInt(seam[7 * LAYERS]), 1);
        assertEquals(126, Byte.toUnsignedInt(seam[8 * LAYERS]), 1);
        byte[] edge = layers(bounded, 32768, 0, 256, 16);
        assertEquals(255, Byte.toUnsignedInt(edge[7 * LAYERS]));
        assertEquals(0, edge[8 * LAYERS]);
    }

    @Test void paddedPacketCoversEveryRequestedEdgeAndRespectsWireLimits() {
        WeatherFrame frame = front(Topology.BOUNDED);
        for (int width : new int[]{64, 86, 170, 4096, 16383, 32768, 58255, 65535, 65536}) {
            for (int at : new int[]{-32768, -523, 0, 1041, 32767}) {
                State p = view(frame, at, -1 - at, width);
                assertTrue(p.span() <= 65536 && p.span() <= 2 * width);
                assertTrue(2 * Math.abs(p.centerX() - at) + width <= p.span());
                assertTrue(2 * Math.abs(p.centerZ() + 1 + at) + width <= p.span());
                assertTrue(p.layers().length <= MAX_GRID * MAX_GRID * LAYERS);
                assertEquals(17, p.token());
                assertEquals(12, p.ageTicks());
            }
        }
        State globe = view(frame, 0, 0, 65536);
        assertEquals(64, globe.grid());
        assertEquals(0, globe.lowCloud(31, 32));
        assertEquals(255, globe.lowCloud(32, 32));
    }
}
