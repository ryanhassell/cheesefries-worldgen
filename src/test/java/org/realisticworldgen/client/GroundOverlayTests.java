package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.ShadowMask;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GroundOverlayTests {
    // Inspect the client entry points without initializing Minecraft or a GPU.
    private static Set<String> calls(String owner, String method) throws IOException {
        var calls = new HashSet<String>();
        try (var in = GroundOverlayTests.class.getResourceAsStream("/org/realisticworldgen/" + owner + ".class")) {
            assertNotNull(in, owner);
            for (var m : ClassFile.of().parse(in.readAllBytes()).methods()) {
                if (!m.methodName().equalsString(method)) continue;
                for (var op : m.code().orElseThrow()) {
                    if (op instanceof InvokeInstruction call) {
                        String target = call.owner().asInternalName();
                        calls.add(target.substring(target.lastIndexOf('/') + 1) + "." + call.name().stringValue());
                    }
                }
            }
        }
        assertFalse(calls.isEmpty(), owner + "." + method);
        return calls;
    }

    @Test void featureQueueOmitsOnlyTheGroundShadowSheet() throws IOException {
        var features = calls("mixin/SurfLevelRendererMixin", "realistic_worldgen$surf");
        assertFalse(features.contains("StormShadowRenderer.submit"));
        for (String kept : List.of("SalarMirror", "WispRenderer", "StormFunnelRenderer", "DustWallRenderer",
                "WeatherLoggedCoverRenderer", "WeatherSurfaceCoatingRenderer", "TrackDecals")) {
            assertTrue(features.contains(kept + ".submit"), kept);
        }
    }

    @Test void skyKeepsStormLightWithoutBuildingTerrainReceivers() throws IOException {
        var sky = calls("client/AirSky", "tick");
        assertFalse(sky.contains("StormShadowRenderer.tick"));
        assertFalse(sky.contains("DistantStormView.shadowCues"));
        assertTrue(sky.contains("DistantStormView.cues"));
        assertTrue(sky.contains("DistantStormGloom.strength"));
        assertTrue(sky.contains("AirStorm.gloom"));
        assertTrue(calls("client/AirSky", "forget").contains("ShadowMaskSource.forget"));
    }

    @Test void raysAndHalosCanStillFindAnOverheadDeck() throws IOException {
        assertTrue(calls("client/CloudRays", "read").contains("ShadowMaskSource.current"));
        assertTrue(calls("client/IceHalo", "read").contains("ShadowMaskSource.current"));
        var mask = new ShadowMask();
        mask.clear(0, 0);
        mask.addDeck(-48, -48, 48, 48, 160, 192, .8);
        // A thin slab can light a halo but falls below the beam threshold.
        assertEquals(.3072, mask.tau(0, 0), 1e-6);
        assertNull(mask.first(0, 64, 0, 0, 1, 0, false, CloudRays.MIN_FAIR_TAU));
        assertNotNull(CloudShadowVolume.maskFirst(mask, 0, 64, 0, 0, 1, 0, true));
        assertNull(CloudShadowVolume.maskFirst(mask, 0, 193, 0, 0, 1, 0, true));
        mask.addDeck(-48, -48, 48, 48, 192, 224, .8);
        assertEquals(.6144, mask.tau(0, 0), 1e-6);
        assertNotNull(mask.first(0, 64, 0, 0, 1, 0, false, CloudRays.MIN_FAIR_TAU));
    }
}
