package org.realisticworldgen.client;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.RAIN;

class GlobeCloudInkTests {
    private static final int SIDE = 16384, SIZE = 384, N = 32;

    private static MapRaster.Camera view(boolean regional) {
        return new MapRaster.Camera(regional, 0, 0, 1, 0, 0, SIDE, SIDE, 63,
                MapRaster.Layer.RELIEF, MapStyle.defaults(), 0, MapProjection.bounded(SIDE));
    }

    private static State bank(int low, int high, int rain) {
        byte[] data = new byte[N * N * 3];
        for (int i = 0; i < data.length; i += 3) {
            data[i] = (byte) low;
            data[i + 1] = (byte) high;
            data[i + 2] = (byte) (rain << 2 | RAIN);
        }
        return new State(1, "test", 0, 0, 0, 0, SIDE, N, data, new byte[0], new byte[0]);
    }

    private static int[] paint(boolean regional, State packet, int ground) {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, ground);
        PlanetWeatherRaster.paint(pixels, SIZE, view(regional), packet);
        return pixels;
    }

    @Test void thinBanksReadOverBothWaterAndForestWithoutFillingTheSky() {
        var thin = bank(36, 0, 0);
        for (int ground : new int[]{0xff125967, 0xff527b42}) {
            var image = paint(false, thin, ground);
            int changed = 0, lit = 0;
            for (int p : image) if (p != ground) {
                changed++;
                if ((p >> 8 & 255) - (ground >> 8 & 255) >= 24) lit++;
            }
            assertTrue(changed > image.length / 4);
            assertTrue(lit > changed / 3);
        }
        int[] fringe = paint(false, bank(0, 36, 0), 0);
        int[] alpha = Arrays.stream(fringe).map(p -> p >>> 24).filter(a -> a > 0).distinct().toArray();
        assertTrue(alpha.length >= 5);
        assertTrue(Arrays.stream(alpha).allMatch(a -> a <= 96 && a % 8 == 0));
    }

    @Test void onlyDenseDryLowCloudCanExceedTheRadarCeiling() {
        var thick = bank(224, 0, 0);
        int[] visible = Arrays.stream(paint(false, thick, 0)).filter(p -> p != 0).toArray();
        assertTrue(Arrays.stream(visible).allMatch(p -> (p >>> 24) <= 222));
        long lit = Arrays.stream(visible).filter(p -> (p >>> 24) >= 192 && (p >> 16 & 255) >= 236).count();
        assertTrue(lit > visible.length / 8);
        long inks = Arrays.stream(visible).map(p -> p & 0xffffff).distinct().count();
        assertTrue(inks >= 4 && inks <= 6);
        for (int[] other : new int[][]{paint(true, thick, 0), paint(false, bank(0, 224, 0), 0),
                paint(false, bank(110, 104, 0), 0), paint(false, bank(224, 0, 58), 0)}) {
            assertTrue(Arrays.stream(other).allMatch(p -> (p >>> 24) <= 160));
        }
    }

    @Test void bankEndsAtClearAirAndLeavesTheHoverReadingUntouched() {
        byte[] data = bank(0, 0, 0).layers();
        for (int i = 0; i < N * N; i++) if (i % N >= N / 2) data[i * 3] = (byte) 224;
        var packet = new State(1, "test", 0, 0, 0, 0, SIDE, N, data, new byte[0], new byte[0]);
        var frame = PlanetAtmosphereLayer.paint(view(false), packet, 0);
        int painted = 0, clear = 0;
        for (int x = 0; x < SIZE; x++) {
            var pos = MapRaster.unproject(SIZE, frame.camera(), x + .5, SIZE / 2 + .5);
            if (pos == null) continue;
            String label = frame.describe(pos[0], pos[1], "");
            int pixel = frame.pixels()[SIZE / 2 * SIZE + x];
            if (label.equals("Clear sky")) {
                assertEquals(0, pixel);
                clear++;
            } else if (label.equals("Low cloud  88%")) {
                assertTrue((pixel >>> 24) > 150);
                painted++;
            }
        }
        assertTrue(clear > 30 && painted > 30);
    }
}
