package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class MapTerrainTransferTests {
    @Test void aFinishedTransferDoesNotLeavePreviousTerrainOrMarkersInTheNextPose() {
        int size = 1024, side = 16384;
        var sample = new AtlasSample(-512, -512, 99, 79, 0xff99ab77, 0xff551122,
                "minecraft:plains", .5f, .2f, 42, 0, 2, 3, 5, 7, .5f, -.66f, 2, 1, 0);
        var scene = new MapRaster.Scene(List.of(new AtlasStore.Cell(sample, 256)),
                List.of(new MapRaster.Marker(-8191, -8191, 0xff991122, MapRaster.Marker.Shape.WAYPOINT, 0)));
        var empty = new MapRaster.Scene(List.of(), List.of());
        var globe = new MapRaster.Camera(false, .7, .3, 1, 0, 0, side, side, 63,
                MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, MapProjection.wrapped(side));
        var seam = new MapRaster.Camera(true, 0, 0, 1, 8190, 8190, 1024, side, 63,
                MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, globe.surface());
        int[] parked = WrappedMap.render(size, globe, scene);
        int[] before = parked.clone();
        int[] transfer = WrappedMap.render(size, globe, empty, null);
        assertNotSame(parked, transfer);
        for (var view : List.of(seam, globe, seam)) {
            for (var data : List.of(scene, empty)) {
                MapFramePolicy.nativePixels(transfer);
                assertSame(transfer, WrappedMap.render(size, view, data, transfer));
                assertArrayEquals(WrappedMap.render(size, view, data), transfer);
            }
        }
        assertArrayEquals(before, parked);
    }
}
