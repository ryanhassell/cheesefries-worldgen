package org.realisticworldgen.client;

import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.fabric.AtlasPackets;

/** The requested survey can move independently of the camera. Never move the cursor or stretch a cell. */
record MapSurveyWindow(int level,int x,int z) {
    static MapSurveyWindow forCamera(MapCamera camera) {
        int level=camera.atlasLevel();
        if(camera.requestsWholePlanet()) return new MapSurveyWindow(level,0,0);
        var surface=camera.surface();
        double x=camera.centerX(),z=camera.centerZ();
        if(!surface.latitudeLongitude()||!surface.wrapsX()||!surface.wrapsZ())
            return new MapSurveyWindow(level,(int)x,(int)z);

        int cell=16<<level,side=camera.side();
        double span=camera.span();
        if(side>64*cell) {
            // A 64-cell span can touch 65 cells. Reserve one cell for the two
            // fractional edges, independent of pan so the LOD cannot oscillate.
            // Custom periods can also have a short last cell and a padded origin.
            boolean tiled=side%32==0&&side%cell==0;
            if(span>(tiled?63:61)*cell) level++;
            else if(tiled&&span>62*cell) {
                // At most half a cell off centre on either axis. Only the request
                // is snapped. The atlas wraps a centre on the positive boundary.
                return new MapSurveyWindow(level,nearest(x,side,cell),nearest(z,side,cell));
            }
        }
        return new MapSurveyWindow(level,(int)Math.floor(x),(int)Math.floor(z));
    }

    private static int nearest(double block,int side,int cell) {
        return (int)Math.round((block+side/2)/cell)*cell-side/2;
    }

    // A matching complete cached view can cover the widening map before
    // the send debounce expires. No requests, cell merging or extrapolation.
    boolean expanding(MapCamera camera,AtlasPackets.View shown) {
        return shown!=null&&shown.topology()==1&&camera.mode()==MapCamera.Mode.REGION
                &&level>shown.level()&&camera.span()>(63L*(16L<<shown.level()));
    }

    boolean matches(AtlasPackets.View cached,AtlasPackets.View shown) {
        return cached!=null&&shown!=null&&cached.last()&&cached.level()==level
                &&cached.dimension().equals(shown.dimension())&&cached.side()==shown.side()
                &&cached.topology()==shown.topology()&&cached.debug()==shown.debug()&&cached.shared()==shown.shared();
    }
}
