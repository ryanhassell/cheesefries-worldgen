package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

class AtmosphereMapNativeGridTests {
    @Test void nativePansMatchPointLookupsAcrossBothEdgesAndCroppedFrames() {
        for (var topology : new Topology[]{Topology.BOUNDED, Topology.WRAPPED}) {
            var g = new AtmosGrid(1, 32, 512, 1, 16384, topology);
            var d = new AtmosDiagnostics(g.count());
            for (int i = 0; i < g.count(); i++) {
                d.cloudLow[i] = (i % 32) / 31f;
                d.cloudMid[i] = (i / 32) / 31f;
                d.cloudHigh[i] = (i % 53) / 52f;
                d.precip[i] = i % 7 * .01f;
                d.rainFrac[i] = i % 3 * .5f;
            }
            var full = FrameQuantizer.build(new AtmosState(1, 100, g.count()), d, g, 847, 0, 0, 0);
            for (var f : new WeatherFrame[]{full, WeatherFrame.window(full, 9, 22, 6)}) {
                for (int cx : new int[]{-8192, -3327, 0, 8191}) {
                    for (int cz : new int[]{-8191, 0, 3585, 8192}) {
                        byte[] expected = new byte[16 * 16 * LAYERS];
                        for (int i = 0; i < 256; i++) {
                            int x = cx + (i % 16 - 8) * 512 + 256;
                            int z = cz + (i / 16 - 8) * 512 + 256;
                            if (topology == Topology.BOUNDED && (x < -8192 || x >= 8192 || z < -8192 || z >= 8192)) continue;
                            int col = f.globalColumnOf(x) - f.originX(), row = f.globalRowOf(z) - f.originZ();
                            if (col < 0 || col >= f.cellsX() || row < 0 || row >= f.cellsZ()) continue;
                            int cell = f.index(col, row);
                            expected[i * LAYERS] = quantize(Math.max(f.value(cell, CLOUD_LOW), f.value(cell, CLOUD_MID)));
                            expected[i * LAYERS + 1] = quantize(f.value(cell, CLOUD_HIGH));
                            expected[i * LAYERS + 2] = precipByte(f.value(cell, PRECIP), f.value(cell, RAIN_FRAC));
                        }
                        assertArrayEquals(expected, layers(f, cx, cz, 8192, 16), topology + " " + cx + "," + cz);
                    }
                }
            }
        }
    }
}
