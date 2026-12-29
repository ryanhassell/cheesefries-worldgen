package org.realisticworldgen.client.clouds.style.b;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.clouds.style.b.PuffyVoxeliser.*;

class PuffyTileLookupTests {
    private static PuffyShapes.Shape box(int tx, int tz) {
        return new PuffyShapes.Shape() {
            {
                minX = tx * TILE; maxX = minX + TILE - 1;
                minZ = tz * TILE; maxZ = minZ + TILE - 1;
                minY = baseY = 256; maxY = 320;
                feature = 128;
            }

            @Override public double sdf(double x, double y, double z) { return 64; }
        };
    }

    @Test void clippedCornersStayDistinctAndRebuildingClearsOldRows() {
        int x = -3, z = 7, r = VIEW_RADIUS_TILES;
        var last = box(x + r, z + r);
        var first = box(x - r, z - r);
        var shapes = new ArrayList<>(List.of(last, first, last, box(x - r - 1, z), box(x, z + r + 1)));
        var grid = new PuffyVoxeliser(shapes, x * TILE + 1, 270, z * TILE + 1, 16);
        grid.voxelise();
        assertEquals(2, grid.clippedShapes);
        assertEquals(List.of(grid.tileAt(x + r, z + r), grid.tileAt(x - r, z - r)), List.copyOf(grid.tiles()));
        assertNull(grid.tileAt(x + r, z - r));
        assertNull(grid.tileAt(x, z));
        assertNull(grid.tileAt(x + r + 1, z + r));
        assertNull(grid.tileAt(x - r, z - r - 1));
        assertEquals(SOLID, grid.stateAt((x - r) * TILE, 264, (z - r) * TILE));
        shapes.clear();
        shapes.add(box(x, z));
        grid.voxelise();
        assertEquals(1, grid.tiles().size());
        assertEquals(EMPTY, grid.stateAt((x - r) * TILE, 264, (z - r) * TILE));
        assertEquals(SOLID, grid.stateAt(x * TILE, 264, z * TILE));
    }

    @Test void lightingSeesAcrossResolutionBoundaryButFaceCullingDoesNot() {
        var grid = new PuffyVoxeliser(List.of(box(-6, -1), box(-5, -1)), 0, 270, 0);
        grid.voxelise();
        assertEquals(4, grid.tileAt(-6, -1).size);
        assertEquals(2, grid.tileAt(-5, -1).size);
        assertEquals(SOLID, grid.stateAt(-321, 265, -1));
        assertEquals(EMPTY, grid.rawFilled(-321, 265, -1, 2));
        assertEquals(SOLID, grid.rawFilled(-320, 265, -1, 2));
        assertEquals(EMPTY, grid.stateAt(-320, 265, 0));
    }
}
