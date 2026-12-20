package org.realisticworldgen.fabric.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.GroundTint;
import org.realisticworldgen.planet.season.SeasonField;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.SeasonWindow;

import static org.junit.jupiter.api.Assertions.*;

class SeasonPacketThresholdTests {
    private record Site(double latitude) implements SeasonField.Climate {
        public int cells() { return 1; }
        public double seasonLatitude(int cell) { return latitude; }
        public double annualRainMm(int cell) { return 750; }
        public double dailyMeanC(int cell, long tick) {
            return 8 + 12 * Math.cos(2 * Math.PI * tick / Year.TICKS);
        }
    }

    private static SeasonField field(double latitude, double frost) {
        var f = new SeasonField(new Site(latitude));
        f.setState(0, 5, 4, 0, 0, 0, 0, 7, frost, 0, 1, 0);
        return f;
    }

    private static byte[] encode(SeasonField f) {
        byte[] bytes = new byte[SeasonFieldPackets.CELL_BYTES];
        SeasonFieldPackets.putCell(bytes, 0, f, 0, 64);
        return bytes;
    }

    @Test void rowsBesideTheEquatorKeepTheirLocalSeasonAcrossTheYear() {
        for (var size : PlanetConfig.Size.values()) {
            var grid = new PlanetGrid(size.config());
            for (int row : new int[]{0, grid.n / 2 - 1, grid.n / 2, grid.n - 1}) {
                var f = field(grid.latitude(grid.index(0, 0, row)), 0);
                var bytes = encode(f);
                for (long tick = 0; tick <= Year.TICKS; tick += 1200) {
                    var server = SeasonLocal.of(f, 0, tick, 64);
                    var client = SeasonFieldPackets.decodeCell(bytes, 0, tick);
                    assertEquals(server.lat() < 0, client.lat() < 0);
                    assertEquals(server.spring(), client.spring());
                    assertEquals(server.shortening(), client.shortening());
                    assertEquals(server.photo(), client.photo());
                }
            }
        }
        assertEquals(0, encode(field(0, 0))[10]);
    }

    @Test void frostAtTheThresholdAndJustAboveItMatchesTheServerAndGroundTint() {
        for (float frost : new float[]{0, Math.nextDown(.5f), .5f, Math.nextUp(.5f), .502069294f, .503f, 1}) {
            var f = field(-.99609375, frost);
            var server = SeasonLocal.of(f, 0, 1227600, 64);
            var client = SeasonFieldPackets.decodeCell(encode(f), 0, 1227600);
            assertEquals(frost > SeasonLocal.FROST_BIT, client.frost());
            assertEquals(server.frost(), client.frost());
            var w = new SeasonWindow(16384, 256, false, 0, 0, 1, 1, 1227600, new SeasonLocal.Cell[]{client});
            assertEquals(server.frost() ? 1.0 : 0.0, GroundTint.display(w.sample(-8160, 64, -8160)).hoar());
        }
    }

    @Test void existingCellLayoutAndUnambiguousCodesArePreserved() {
        assertEquals(14, SeasonFieldPackets.CELL_BYTES);
        byte[] cells = new byte[42];
        SeasonFieldPackets.putCell(cells, 14, field(-.5, .5), 0, 64);
        assertNull(SeasonFieldPackets.decodeCell(cells, 0, 0));
        assertNull(SeasonFieldPackets.decodeCell(cells, 28, 0));
        assertEquals(-63, cells[14 + 10]);
        assertEquals(100, cells[14 + 13] & 255);
        var previous = SeasonFieldPackets.decodeCell(cells, 14, 0);
        assertFalse(previous.frost());
        assertTrue(previous.shortening());
        assertEquals(64, previous.hCell());
        assertEquals(127, encode(field(1, 1))[10]);
        assertEquals(-127, encode(field(-1, 1))[10]);
        assertEquals(200, encode(field(1, 1))[13] & 255);
    }
}
