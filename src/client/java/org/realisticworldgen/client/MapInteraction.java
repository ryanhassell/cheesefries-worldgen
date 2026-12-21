package org.realisticworldgen.client;

import java.util.EnumSet;
import java.util.List;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.atlas.GlobeChart;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapRaster;

final class MapInteraction {
    private MapInteraction() {}

    record Center(int x, int z) {}

    private static boolean outside(double coordinate, double half) {
        return coordinate < -half || coordinate >= half;
    }

    // Keep the raw inverse projection available for transforms. Only a
    // playable block may be hovered, described, pinned or double-clicked.
    static double[] pick(int size, MapRaster.Camera view, double x, double y) {
        return pick(size, view, x, y, null);
    }

    static double[] pick(int size, MapRaster.Camera view, double x, double y, GlobeChart chart) {
        var world = WrappedMap.pick(size, view, x, y, chart);
        if (world == null || !view.surface().bordered()) return world;
        double half = view.side() * .5;
        if (view.regional() && (outside(world[0], half) || outside(world[1], half))) return null;
        // On the globe the closing meridian and south pole can return +half.
        world[0] = Math.min(world[0], Math.nextDown(half));
        world[1] = Math.min(world[1], Math.nextDown(half));
        return world;
    }

    // A bounded overview can have margins because it keeps the globe's
    // centre. Pinching into a margin must not pull more empty space into
    // view. Keep each valid axis under the pointer, even during easing.
    static void zoomAt(MapCamera camera, double steps, double sensitivity, double fx, double fy, boolean animate) {
        if (steps > 0 && camera.mode() == MapCamera.Mode.REGION && camera.surface().bordered()) {
            double half = camera.side() * .5;
            if (outside(camera.centerX() + (fx - .5) * camera.span(), half)) fx = .5;
            if (outside(camera.centerZ() + (fy - .5) * camera.span(), half)) fy = .5;
        }
        camera.zoomAt(steps, sensitivity, fx, fy, animate);
    }

    // Match the block at the visible centre, including negative fractional positions.
    // Use input coordinates only before the first terrain frame is displayed.
    static Center center(MapRaster.Camera drawn, MapCamera input) {
        double x = drawn == null ? input.centerX() : drawn.centerX();
        double z = drawn == null ? input.centerZ() : drawn.centerZ();
        // The flat camera folds +half to -half. The globe has distinct poles.
        var surface = drawn == null ? input.surface() : drawn.surface();
        if (surface.latitudeLongitude() && surface.wrapsZ() && z == -surface.side() * .5
                && (drawn == null ? input.mode() == MapCamera.Mode.GLOBE : !drawn.regional())
                && (drawn == null ? input.pitch() : drawn.pitch()) < 0)
            z = Math.nextDown(surface.side() * .5);
        // The bounded camera can pan exactly to the outer line of the last block.
        if (surface.bordered()) {
            double last = Math.nextDown(surface.side() * .5);
            x = Math.min(x, last);
            z = Math.min(z, last);
        }
        return new Center((int)Math.floor(x), (int)Math.floor(z));
    }

    // Yaw is about the planet's north axis. Beyond either pole positive
    // yaw moves the visible centre left. Reverse only the horizontal input,
    // without amplifying it near a pole or changing the pose or zoom.
    private static boolean inverted(MapCamera camera) {
        return camera.mode() == MapCamera.Mode.GLOBE && Math.cos(camera.pitch()) < 0;
    }

    static double horizontal(MapCamera camera, double dx) {
        return inverted(camera) ? -dx : dx;
    }

    static EnumSet<MapCamera.Action> gamepad(MapCamera camera, float[] axes, byte[] buttons,
                                             byte[] previous, double seconds, double sensitivity) {
        if (inverted(camera) && axes != null && buttons != null && axes.length >= 6 && buttons.length >= 15) {
            // Match MapCamera's GLFW layout. Keep the caller's input and
            // the button history used for discrete actions unchanged.
            if (axes[0] != 0) {
                axes = axes.clone();
                axes[0] = -axes[0];
            }
            if (buttons[12] != buttons[14]) {
                buttons = buttons.clone();
                byte right = buttons[12];
                buttons[12] = buttons[14];
                buttons[14] = right;
            }
        }
        return camera.gamepad(axes, buttons, previous, seconds, sensitivity);
    }

    // MapCamera.drag interprets one unit at sensitivity 1 as .012 radians on the globe.
    static void turn(MapCamera camera, double yaw, double pitch) {
        camera.drag(yaw, pitch, 1, 1 / .012);
    }

    // Match pointer motion at the centre of a front-facing globe, independent of texture resolution.
    static double radiansPerPixel(MapCamera camera, int guiSize, double sensitivity) {
        return sensitivity / (guiSize * MapCamera.GLOBE_SCALE * camera.globeZoom());
    }

    static void drag(MapCamera camera, double dx, double dy, int guiSize, double sensitivity) {
        if (camera.mode() == MapCamera.Mode.GLOBE) {
            double radians = radiansPerPixel(camera, guiSize, sensitivity);
            turn(camera, horizontal(camera, dx) * radians, dy * radians);
        } else {
            camera.drag(dx, dy, guiSize, sensitivity);
        }
    }

    // AtlasStore.view and AtlasReveal.window emit one representative per LOD cell in row-major
    // order. Sparse cells retain that order across packet pages. No per-frame scan or second index.
    static AtlasSample sample(List<AtlasStore.Cell> points, int side, int level, double x, double z) {
        int cx = (int) Math.floor(x / 16), cz = (int) Math.floor(z / 16);
        int half = (side + 31) / 32;
        int gx = (cx + half) >> level, gz = (cz + half) >> level;
        int lo = 0, hi = points.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            var cell = points.get(mid);
            var s = cell.sample();
            int row = (s.chunkZ() + half) >> level, col = (s.chunkX() + half) >> level;
            if (row < gz || row == gz && col < gx) lo = mid + 1;
            else if (row > gz || col > gx) hi = mid - 1;
            else {
                // A partially surveyed footprint only proves its recorded chunk.
                boolean exact = s.chunkX() == cx && s.chunkZ() == cz;
                return exact || cell.explored() == (1L << (2 * level)) ? s : null;
            }
        }
        return null;
    }
}
