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
            // span links zoom modes. On the globe, longitude advances by 2 pi / side
            // per block. At the centre the radial part of the cube projection is
            // along the sightline, so only the scaled east-west tangent is visible.
            var d = MapCamera.viewDirection(cam.yaw(), cam.pitch());
            double dominant = Math.max(Math.abs(d.y()), Math.max(Math.abs(d.x()), Math.abs(d.z())));
            double equator = size * MapCamera.GLOBE_SCALE * cam.zoom() * (2 * Math.PI / cam.side());
            pixelsPerBlock = equator * Math.sqrt(d.x() * d.x() + d.z() * d.z()) / dominant;
            // The widest tangent is at an equatorial face seam. Pick one round
            // distance for this zoom so rotating never switches units back and forth.
            target = size / (4 * equator * Math.sqrt(2));
        }
        int unit = (int) Math.pow(10, Math.floor(Math.log10(target)));
        int metres = unit * (target >= 5 * unit ? 5 : target >= 2 * unit ? 2 : 1);
        int width = (int) Math.round(metres * pixelsPerBlock);
        // Longitude collapses at a pole. Don't draw two end caps with no readable interval.
        return width < 4 ? null : new PlanetMapScale(metres, width);
    }
}
