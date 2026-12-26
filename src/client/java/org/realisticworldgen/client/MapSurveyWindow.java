package org.realisticworldgen.client;

import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.fabric.AtlasPackets;

/** The requested survey can move independently of the camera. Never move the cursor or stretch a cell. */
record MapSurveyWindow(int level,int x,int z) {
    String key(boolean pocket,String dimension,int side,boolean wrapped) {
        int[] origin=AtlasStore.viewOrigin(((side+31)/32)*2,x,z,level,wrapped);
        return (pocket?"ink|":"")+dimension+"|"+side+"|"+level+"|"+origin[0]+"|"+origin[1];
    }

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

    // A full survey takes 32 ticks to arrive. Small pointer-anchored zooms
    // and drags must not keep restarting it while the same detail still fits.
    MapSurveyWindow retain(MapCamera camera,MapSurveyWindow sent) {
        if(sent==null || sent.level!=level || camera.mode()!=MapCamera.Mode.REGION) return this;
        int cell=16<<level, side=camera.side();
        if(side<=64L*cell || side%(2*cell)!=0 || !camera.surface().latitudeLongitude()) return this;
        // The origin rounds to a cell boundary (at most one cell). Keep three
        // more neighbours for edge strokes and the corner height/shade stencil.
        double slack=28.0*cell-camera.span()*.5;
        if(slack<0) return this;
        double dx=camera.centerX()-sent.x, dz=camera.centerZ()-sent.z;
        if(camera.surface().wrapsX() && camera.surface().wrapsZ()) {
            dx-=side*Math.rint(dx/side);
            dz-=side*Math.rint(dz/side);
        }
        return Math.abs(dx)<=slack && Math.abs(dz)<=slack?sent:this;
    }

    private static int nearest(double block,int side,int cell) {
        return (int)Math.round((block+side/2)/cell)*cell-side/2;
    }

    // A matching complete cached view can cover the widening map before
    // the send debounce expires. No requests, cell merging or extrapolation.
    boolean expanding(MapCamera camera,AtlasPackets.View shown) {
        if(shown==null||camera.mode()!=MapCamera.Mode.REGION||level<=shown.level()) return false;
        long cell=16L<<shown.level();
        if(shown.topology()==1) return camera.span()>63*cell;
        if(shown.topology()!=0||!camera.surface().bordered()||shown.side()!=camera.side()) return false;
        // A bounded view has no seam allowance. Reuse the complete wider
        // survey as soon as either axis exceeds the old 64-cell footprint.
        // At corners leave the finer detail alone while only the margins grow.
        double nearerAxis=Math.min(Math.abs(camera.centerX()),Math.abs(camera.centerZ()));
        double visible=Math.min(camera.span(),(camera.side()+camera.span())*.5-nearerAxis);
        return visible>64*cell;
    }

    boolean matches(AtlasPackets.View cached,AtlasPackets.View shown) {
        return cached!=null&&shown!=null&&cached.last()&&cached.level()==level
                &&cached.dimension().equals(shown.dimension())&&cached.side()==shown.side()
                &&cached.topology()==shown.topology()&&cached.debug()==shown.debug()&&cached.shared()==shown.shared();
    }
}
