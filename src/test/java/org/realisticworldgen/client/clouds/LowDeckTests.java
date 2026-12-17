package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.gpu.PackedTile;

import javax.imageio.ImageIO;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class LowDeckTests {
    @Test void onlySharedBasesUseTheMidLayer() {
        assertTrue(LowDeck.merged(.9, 220.5, 220));
        assertFalse(LowDeck.merged(.9, 221, 220));
        assertFalse(LowDeck.merged(0, 220, 220));
    }

    @Test void followsTheUploadedBodyInCloudSpaceAndInvalidatesOnReplacement() {
        var faces = new PackedFace.Builder();
        faces.add(2, 15, 3, 1, false, 0, 0x555555);
        faces.add(2, 11, 3, 0, false, 3, 0x654321);
        faces.add(2, 6, 3, 0, false, 0, 0x123456);
        var mesh = new PackedTile(1, PackedTile.Faces.of(faces.pack()), null, -64, 88, -128, 8, 2, 8);
        var probe = new LowDeck.Probe();
        LowDeck read = probe.read(mesh, -48, -104);
        assertEquals(110, read.baseY());
        assertEquals(0x654321, PackedFace.rgb(read.lightWord()));
        assertSame(read, probe.read(mesh, -40.1, -96.1));
        assertSame(LowDeck.CLEAR, probe.read(mesh, -40, -96.1));
        assertEquals(read, probe.read(mesh, -48, -104));
        assertSame(LowDeck.CLEAR, probe.read(new PackedTile(1, null, null, -64, 88, -128, 8, 2, 8), -48, -104));
        assertSame(LowDeck.CLEAR, probe.read(null, -48, -104));
    }

    @Test void repeatSamplerMatchesTheCpuLatticeAndIsContinuousAtZero() throws IOException {
        try (var stream = getClass().getResourceAsStream("/assets/realistic_worldgen/textures/environment/cloud_noise.png")) {
            assertNotNull(stream);
            var noise = ImageIO.read(stream);
            assertEquals(256, noise.getWidth());
            assertEquals(256, noise.getHeight());
            for (int z = 0; z < 256; z++) for (int x = 0; x < 256; x++) {
                assertEquals(FaceLightTerms.texel(x, z), noise.getRGB(x, z) >> 16 & 255);
                double m = FaceLightTerms.mottle(x - 128.5, z - 128.5);
                assertTrue(m >= .88 && m <= 1.12);
            }
        }
        assertEquals(FaceLightTerms.mottle(0, 0), .88 + .24 * FaceLightTerms.texel(0, 0) / 255, 1e-9);
        assertEquals(FaceLightTerms.mottle(-1e-7, -30), FaceLightTerms.mottle(1e-7, -30), 1e-7);
    }

    @Test void onlyStyleABottomFacesChange() {
        double[] half = {.5, .5, .5}, light = {0, 1, 0};
        for (boolean b : new boolean[]{false, true}) {
            var env = new FaceLightTerms.Env(b, half, half, half, half, half, 0);
            for (int direction = 0; direction < 6; direction++) {
                double[] c = FaceLightTerms.lit(0xff0000, direction, 0, env, light, 0, 33, -9);
                assertEquals(!b && direction == 0 ? .5 * FaceLightTerms.mottle(33, -9) : .5, c[0], 1e-7);
            }
        }
    }
}
