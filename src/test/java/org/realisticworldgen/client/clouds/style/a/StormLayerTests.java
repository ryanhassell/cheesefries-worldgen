package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.RainShaft;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;

import static org.junit.jupiter.api.Assertions.*;

class StormLayerTests {
    private static StyleAEnvelope.Storm storm(int code, int lod, double base, double ground) {
        double rate = FrameQuantizer.logValue(code, FrameQuantizer.RATE_X0);
        var cell = new CloudCell(439209428, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                0, 0, 1.546, .414, 1050, .48, 28, rate, 6, base, base + 260, base + 272,
                base + 224, base + 260, 1470, .966, .259);
        var volume = StormVolume.of(cell);
        return new StyleAEnvelope.Storm(volume, RainShaft.of(volume, ground, 0), lod,
                SupercellProfile.of(cell, volume, ground), false);
    }

    @Test void rainDepthCannotMoveTheTowerOrItsStretchPivot() {
        // Codes 29 to 30 used to lift an eight-block grid by 7.38 blocks.
        for (int lod = 0; lod <= 3; lod++) {
            var dry = storm(0, lod, 258, 63);
            for (int code : new int[]{1, 29, 30, 41, 42, 52, 53, 90}) {
                var wet = storm(code, lod, 258, 63);
                assertEquals(dry.drawnBaseY(), wet.drawnBaseY(), 1e-8);
                assertEquals(0, (dry.originY() - wet.originY()) % wet.layerSize(), 1e-8);
            }
            assertEquals(dry.drawnBaseY(), storm(90, lod, 258, 195).drawnBaseY(), 1e-8);
            assertEquals(dry.drawnBaseY() + .125, storm(90, lod, 258.125, 63).drawnBaseY(), 1e-8);
        }
    }

    @Test void wetCoreStillLowersAndMeetsItsShaft() {
        for (int lod = 0; lod <= 3; lod++) {
            var storm = storm(90, lod, 258, 63);
            var shaft = RainShaft.of(storm.volume(), 63, 0);
            int[] span = storm.compute(shaft.centreX, shaft.centreZ);
            assertTrue(span.length >= 2 && span[0] >= 0);
            double bottom = storm.originY() + span[0] * storm.layerSize();
            assertTrue(bottom < storm.drawnBaseY());
            assertTrue(bottom <= shaft.baseCoreY && bottom >= 63);
            assertTrue(storm.originY() + span[1] * storm.layerSize() > shaft.baseCoreY);
        }
    }
}
