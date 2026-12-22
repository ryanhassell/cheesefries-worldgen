package org.realisticworldgen.client;

import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapRaster;

/** Horizontal block scale at the displayed centre, measured on the sea-level surface. */
record PlanetMapScale(int metres, int width) {
    static PlanetMapScale at(MapRaster.Camera cam, int size) {
        double pixelsPerBlock = size / cam.span();
        double target = cam.span() / 4;
        if (!cam.regional()) {
            if (!cam.surface().latitudeLongitude()) return null;
            // A horizontal chord can cross a fold or change latitude. Measure it
            // through the same inverse projection that resolves a map click.
            double middle = size * .5, step = .001;
            var a = MapRaster.unproject(size, cam, middle - step, middle);
            var b = MapRaster.unproject(size, cam, middle + step, middle);
            if (a == null || b == null) return null;
            double dx = Math.IEEEremainder(b[0] - a[0], cam.side());
            double distance = Math.hypot(dx, b[1] - a[1]);
            if (!(distance > 0)) return null;
            pixelsPerBlock = 2 * step / distance;
            // A face spans a quarter turn. Pick the round distance once per
            // zoom using its face-on equatorial width to avoid flickering units.
            target = cam.side() / (32 * MapCamera.GLOBE_SCALE * cam.zoom());
        }
        int unit = (int) Math.pow(10, Math.floor(Math.log10(target)));
        int metres = unit * (target >= 5 * unit ? 5 : target >= 2 * unit ? 2 : 1);
        int width = (int) Math.round(metres * pixelsPerBlock);
        // Longitude collapses at a pole. Don't draw two end caps with no readable interval.
        return width < 4 ? null : new PlanetMapScale(metres, width);
    }
}
