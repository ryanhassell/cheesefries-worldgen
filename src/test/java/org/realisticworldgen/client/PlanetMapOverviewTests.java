package org.realisticworldgen.client;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.planet.PlanetConfig.Topology;

import static org.junit.jupiter.api.Assertions.*;

class PlanetMapOverviewTests {
    private static final int SIDE = 16384;

    private static MapRaster.Camera pose(MapCamera camera) {
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    private static PlanetMapCloudOverlayPolicy.Frame request(MapCamera camera) {
        return PlanetMapCloudOverlayPolicy.frame(camera.mode() == MapCamera.Mode.GLOBE,
                Topology.BOUNDED.ordinal(), SIDE, camera.centerX(), camera.centerZ(), camera.span());
    }

    // A full-width answer has zero snap margin, so it retains the requested centre.
    private static AtmosphereMapPackets.State answer(int token, PlanetMapCloudOverlayPolicy.Frame frame, int wind) {
        var mark = ByteBuffer.allocate(12);
        mark.putShort((short)0).putShort((short)0).putShort((short)860);
        mark.put((byte)40).put((byte)20).put((byte)AtmosphereMapPackets.CYCLONE).put((byte)wind);
        return new AtmosphereMapPackets.State(token, "test", token * 100L, 0,
                frame.centerX(), frame.centerZ(), frame.span(), 32, new byte[32 * 32 * 3], mark.array(), new byte[0]);
    }

    @Test void latestStormSurvivesFractionalPanAndReturnToGlobe() {
        var camera = new MapCamera(MapProjection.bounded(SIDE));
        camera.lookAt(1200.5, -2349.5, false);
        var sky = new PlanetAtmosphereLayer();
        var old = answer(1, request(camera), 49);
        sky.receive(old, camera.surface(), 0);
        camera.toggleView(false);
        var fresh = answer(2, request(camera), 50);
        sky.receive(fresh, camera.surface(), 5_000_000_000L);
        for (int i = 0; i < 20; i++) {
            var selected = sky.request(pose(camera), 5_000_000_001L + i);
            assertSame(fresh, selected.data());
            assertEquals(50, selected.data().storm(0).strength());
            camera.drag(.25, -.5, 336, 1);
        }
        camera.toggleView(false);
        assertSame(fresh, sky.select(pose(camera), 7_000_000_000L).data());
        assertNull(sky.select(pose(camera), 20_000_000_000L));
    }

    @Test void fullWidthBoundedPanDoesNotChangeTheRequestKey() {
        var camera = new MapCamera(MapProjection.bounded(SIDE));
        var globe = request(camera);
        camera.toggleView(false);
        for (double x : new double[]{-8192, -7000.5, 0, 4321.25, 8191}) {
            camera.lookAt(x, -x, false);
            assertEquals(globe, request(camera));
        }
        camera.zoomTo(SIDE - .5, false);
        assertEquals(globe, request(camera));
    }

    @Test void aFractionalStripCannotKeepThePreviousGlobeStormAfterASmallZoom() {
        for (boolean alongX : new boolean[]{true, false}) {
            var camera = new MapCamera(MapProjection.bounded(SIDE));
            var sky = new PlanetAtmosphereLayer();
            sky.receive(answer(1, request(camera), 49), camera.surface(), 0);
            camera.toggleView(false);
            MapInteraction.zoomAt(camera, .1, 1, .5, .5, false);
            MapInteraction.drag(camera, alongX ? 6 : 0, alongX ? 0 : 6, 336, 1);
            var view = pose(camera);
            var area = request(camera);
            // Small planet. The nearest 512-block grid line is -512, so
            // the server clamps that axis at the full sheet's snap margin.
            int margin = (SIDE - area.span()) / 2;
            int x = alongX ? Math.max(-512, area.centerX() - margin) : 0;
            int z = alongX ? 0 : Math.max(-512, area.centerZ() - margin);
            var packet = new PlanetMapCloudOverlayPolicy.Frame(x, z, SIDE);
            var fresh = answer(2, packet, 50);
            sky.receive(fresh, camera.surface(), 5_000_000_000L);
            assertSame(fresh, sky.request(view, 5_000_000_001L).data(), "fresh radar should cover the view");
            // A real pan past the packet still uses the overview.
            MapInteraction.drag(camera, alongX ? -4 : 0, alongX ? 0 : -4, 336, 1);
            assertEquals(1, sky.request(pose(camera), 5_000_000_002L).data().token());
        }
    }

    @Test void preserveRegionalCentresWrappedSeamsAndCubeLayout() {
        var local = PlanetMapCloudOverlayPolicy.frame(false, Topology.BOUNDED.ordinal(), SIDE, -63.25, 17.9, 1023.25);
        assertEquals(new PlanetMapCloudOverlayPolicy.Frame(-64, 17, 1024), local);
        var wrapped = PlanetMapCloudOverlayPolicy.frame(false, Topology.WRAPPED.ordinal(), SIDE, 8191.5, -8191.5, SIDE);
        assertEquals(new PlanetMapCloudOverlayPolicy.Frame(8191, -8192, SIDE), wrapped);
        var cube = PlanetMapCloudOverlayPolicy.frame(true, Topology.CUBE.ordinal(), SIDE, 80, 20, SIDE);
        assertEquals(new PlanetMapCloudOverlayPolicy.Frame(SIDE / 2, 0, SIDE * 4), cube);
    }
}
