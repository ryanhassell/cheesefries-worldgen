package org.realisticworldgen.client;

import java.util.List;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapRaster;

final class MapInteraction {
    private MapInteraction() {}

    record Center(int x, int z) {}

    // Match the block at the visible centre, including negative fractional positions.
    // Use input coordinates only before the first terrain frame is displayed.
    static Center center(MapRaster.Camera drawn, MapCamera input) {
        double x = drawn == null ? input.centerX() : drawn.centerX();
        double z = drawn == null ? input.centerZ() : drawn.centerZ();
        return new Center((int)Math.floor(x), (int)Math.floor(z));
    }

    // MapCamera.drag takes angular steps on the globe, but a fraction of the viewport on a flat map.
    // Match pointer motion at the centre of a front-facing globe, independent of texture resolution.
    static void drag(MapCamera camera, double dx, double dy, int guiSize, double sensitivity) {
        if (camera.mode() == MapCamera.Mode.GLOBE) {
            double pixelsPerRadian = guiSize * MapCamera.GLOBE_SCALE * camera.globeZoom();
            sensitivity /= .012 * pixelsPerRadian;
        }
        camera.drag(dx, dy, guiSize, sensitivity);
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
