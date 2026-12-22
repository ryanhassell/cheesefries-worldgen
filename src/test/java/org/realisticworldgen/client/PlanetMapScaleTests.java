package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class PlanetMapScaleTests {
    private static MapRaster.Camera view(MapCamera camera) {
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    // Sample a short chord with the picking implementation. Unlike the scale calculation,
    // this intersects the displayed cube and goes back to block coordinates.
    static double metresPerPixel(MapRaster.Camera cam, int size) {
        double centre = size * .5, step = .0001;
        var a = MapRaster.unproject(size, cam, centre - step, centre);
        var b = MapRaster.unproject(size, cam, centre + step, centre);
        double dx = Math.abs(b[0] - a[0]);
        return Math.hypot(Math.min(dx, cam.side() - dx), b[1] - a[1]) / (2 * step);
    }

    @Test void small847VisibleCentre() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        camera.lookAt(1200.5, -2349.5, false);
        var cam = view(camera);
        var bar = PlanetMapScale.at(cam, 336);
        assertEquals(1000, bar.metres());
        assertEquals(bar.metres() / metresPerPixel(cam, 336), bar.width(), .5001);
    }

    @Test void roundDistanceStaysFixedWhileRotatingAcrossFacesAndEdgeMeridian() {
        for (var surface : new MapProjection.Surface[]{MapProjection.bounded(16384), MapProjection.wrapped(65536)}) {
            for (int size : new int[]{195, 336, 511}) for (int zoom : new int[]{-20, 0, 20}) {
                var camera = new MapCamera(surface);
                camera.zoom(zoom, 1, false);
                int length = PlanetMapScale.at(view(camera), size).metres();
                for (int i = -16; i <= 16; i++) for (int j = -6; j <= 6; j++) {
                    camera.lookAt(i * surface.side() / 32.0, j * surface.side() / 16.0, false);
                    var cam = view(camera);
                    var bar = PlanetMapScale.at(cam, size);
                    double expected = length / metresPerPixel(cam, size);
                    if (expected < 3.4999) {assertNull(bar); continue;}
                    assertNotNull(bar);
                    assertEquals(length, bar.metres());
                    assertEquals(expected, bar.width(), .5001);
                    assertTrue(bar.width() <= Math.round(size * .25));
                }
            }
        }
    }

    @Test void equatorialRulerForeshortensFromFaceCentreToFold() {
        int side = 16384, size = 511;
        var camera = new MapCamera(MapProjection.bounded(side));
        for (double u : new double[]{0, .5, 1}) {
            camera.lookAt(u * side / 8, 0, false);
            var cam = view(camera);
            var bar = PlanetMapScale.at(cam, size);
            assertNotNull(bar);
            double faceOn = size * MapCamera.GLOBE_SCALE * cam.zoom() * 8 / side;
            assertEquals(bar.metres() * faceOn / Math.hypot(1, u), bar.width(), .5001);
        }
    }

    @Test void noFalseEastWestRulerAtEitherPole() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        for (int z : new int[]{-8192, 8191}) {
            camera.lookAt(0, z, false);
            assertNull(PlanetMapScale.at(view(camera), 336));
        }
    }

    @Test void flatMapRetainsTheOriginalScaleEvenAtThePole() {
        var camera = new MapCamera(MapProjection.wrapped(16384));
        camera.setMode(MapCamera.Mode.REGION, false);
        camera.zoom(-100, 1, false);
        camera.lookAt(8191, -8192, false);
        assertEquals(new PlanetMapScale(2000, 41), PlanetMapScale.at(view(camera), 336));
        camera.zoom(100, 1, false);
        assertEquals(new PlanetMapScale(10, 53), PlanetMapScale.at(view(camera), 336));
    }
}
