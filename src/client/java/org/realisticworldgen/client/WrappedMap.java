package org.realisticworldgen.client;

import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;
import org.realisticworldgen.atlas.GlobeChart;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapIcons;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.Waypoints;
import org.realisticworldgen.planet.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Display the nearest copy on a flat wrapped survey, but pick in the planet's canonical coordinates. */
final class WrappedMap {
    private WrappedMap() {}

    private static boolean wraps(MapRaster.Camera c) {
        return c.surface().latitudeLongitude() && c.surface().wrapsX() && c.surface().wrapsZ();
    }

    // Positive half belongs to the negative edge, as in MapCamera. IEEEremainder alternates on ties.
    static double offset(MapRaster.Camera c, double delta) {
        if (!wraps(c)) return delta;
        double half=c.side()*.5;
        if (delta>=-half && delta<half) return delta;
        return delta-c.side()*Math.floor((delta+half)/c.side());
    }

    static double[] pick(int size, MapRaster.Camera c, double px, double py) {
        return pick(size,c,px,py,null);
    }

    static double[] pick(int size, MapRaster.Camera c, double px, double py, GlobeChart chart) {
        var world=MapRaster.unproject(size,c,px,py,chart);
        if (world!=null && wraps(c)) {
            world[0]=offset(c,world[0]);
            // A hit exactly on the globe's south pole belongs to the final
            // southern block. Wrapping +half would put it on the north face.
            world[1]=c.regional()?offset(c,world[1]):Math.min(world[1],Math.nextDown(c.side()*.5));
        }
        return world;
    }

    static double[] screen(int size, MapRaster.Camera c, double x, double z) {
        return screen(size,c,x,z,null);
    }

    static double[] screen(int size, MapRaster.Camera c, double x, double z, GlobeChart chart) {
        if (wraps(c)) {
            // Older flat maps could save an adjacent copy. A period in Z
            // inverts a globe direction, so fold before projecting it.
            double cx=c.regional()?c.centerX():0, cz=c.regional()?c.centerZ():0;
            x=cx+offset(c,x-cx);
            z=cz+offset(c,z-cz);
        }
        var p=project(size,c,x,z,c.sea()+8,chart);
        // A visible cube face can extend outside a zoomed texture. Use the
        // anchor, not the sprite's overhang, for drawing, names and picking.
        if (p[0]<0 || p[1]<0 || p[0]>=size || p[1]>=size) p[3]=0;
        return p;
    }

    /** The first cube surface on the camera ray owns the marker. A depth
     *  above zero only selects a hemisphere and can include a hidden face. */
    static double[] project(int size, MapRaster.Camera c, double x, double z, double height) {
        return project(size,c,x,z,height,null);
    }

    static double[] project(int size, MapRaster.Camera c, double x, double z, double height, GlobeChart chart) {
        // A ridge can hide a point on a front face or extend beyond the old cube.
        // Keep the mesh ray's visibility decision in both cases.
        if (MapRaster.chartCompatible(c,chart)) return MapRaster.screen(size,c,x,z,height,chart);
        var screen=MapRaster.screen(size,c,x,z,height);
        if(c.regional()) return screen;
        var p=c.surface().direction(x,z);
        var eye=MapCamera.unrotate(new Vec3(0,0,1),c.yaw(),c.pitch());
        // On a fold either incident face may be visible. Ignore roundoff on
        // axis-aligned cameras so a face seen exactly edge-on stays hidden.
        double edge=Math.max(Math.abs(p.x()),Math.max(Math.abs(p.y()),Math.abs(p.z())))-1e-12;
        boolean visible=Math.abs(p.x())>=edge&&p.x()*eye.x()>1e-12
                ||Math.abs(p.y())>=edge&&p.y()*eye.y()>1e-12
                ||Math.abs(p.z())>=edge&&p.z()*eye.z()>1e-12;
        screen[3]=visible?1:0;
        return screen;
    }

    // Compare against the drawn pose, not raw longitude/latitude distances.
    // Two nearby banners may straddle the closing meridian or a polar fold.
    static int nearestAt(List<Waypoints.Waypoint> points, String dimension, MapRaster.Camera c,
                         int size, double px, double py) {
        return nearestAt(points,dimension,c,size,px,py,null);
    }

    static int nearestAt(List<Waypoints.Waypoint> points, String dimension, MapRaster.Camera c,
                         int size, double px, double py, GlobeChart chart) {
        return paintedAt(points,dimension,c,c,size,px,py,chart);
    }

    // A regional preview moves and scales the whole bitmap, including its flags.
    // Test the frame actually drawn, even if the next upload has already arrived.
    static int paintedAt(List<Waypoints.Waypoint> points, String dimension, MapRaster.Camera c,
                         MapRaster.Camera shown, int size, double px, double py, GlobeChart chart) {
        if (c==null || !(px>=0 && py>=0 && px<size && py<size)) return -1;
        var preview=c.equals(shown)?null:MapFramePolicy.preview(c,shown);
        if (preview!=null) {
            px=(px-preview.x()*size)/preview.scale();
            py=(py-preview.y()*size)/preview.scale();
            if (!(px>=0 && py>=0 && px<size && py<size)) return -1;
        }
        int best=-1, banner=-1, last=-1;
        boolean atFoot=false;
        int scale=markerScale(size,c);
        double[][] anchors=preview==null && points.size()>1?new double[points.size()][]:null;
        double radius=size*.04, limit=radius*radius;
        for (int i=0;i<points.size();i++) {
            var point=points.get(i);
            if (!point.dimension().equals(dimension)) continue;
            var anchor=screen(size,c,point.x(),point.z(),chart);
            if (anchor[3]<=0) continue;
            if (anchors!=null) anchors[i]=anchor;
            last=i;
            // Both projections paint flags in list order. The last opaque pixel wins.
            if (bannerAt(anchor,scale,(int)px,(int)py)) banner=i;
            // During a cropped preview a nearby pole can be entirely off screen.
            if (preview!=null) continue;
            double dx=anchor[0]-px, dy=anchor[1]-py;
            double distance=dx*dx+dy*dy;
            if (distance<=limit) {
                best=i;
                limit=distance;
                // Exact integers belong to their painted row. A reprojected pole
                // can instead land a few ulps past a flag's planted foot.
                long cy=Math.round(anchor[1]);
                atFoot=!c.regional() && py>cy && py-cy<=8*Math.ulp(py)
                        && Math.abs(px-Math.round(anchor[0]))<=scale;
            }
        }
        if (banner>=0 && (!atFoot || banner>=best)) return banner;
        if (best>=0 && !c.regional() && pick(size,c,px,py,chart)==null) return banner;
        if (anchors==null || best<0 || best==last) return best;
        // A nearby foot can be completely covered by several later banners.
        // On a proximity click, visit them front to back and ignore any flag
        // without a single exposed pixel.
        var covered=new java.util.BitSet(size*size);
        limit=radius*radius;
        int visible=-1;
        for (int i=last;i>=0;i--) {
            double[] a=anchors[i];
            if (a==null) continue;
            double dx=a[0]-px, dy=a[1]-py;
            // Even the top and flipped bottom of two overlapping flags
            // cannot span more than two icon heights plus rounding.
            double reach=radius+2*MapIcons.BANNER.rows().length*scale+1;
            if (Math.abs(dx)>reach || Math.abs(dy)>reach) continue;
            if (!stamp(size,null,covered,MapIcons.BANNER,a,scale,-1)) continue;
            double d=dx*dx+dy*dy;
            if (d<limit || (visible<0 && d<=limit)) {
                limit=d;
                visible=i;
            }
            if (i==best) return best;
        }
        return banner>=0?banner:visible;
    }

    private static int markerScale(int size, MapRaster.Camera c) {
        return Math.max(1,(int)Math.round(size/160.0*c.style().markerScale()));
    }

    private static boolean inverted(MapIcons.Sprite icon,int cy,int scale) {
        return icon.anchorY()==icon.rows().length && cy*2<icon.rows().length*scale;
    }

    private static boolean bannerAt(double[] anchor,int scale,int px,int py) {
        var icon=MapIcons.BANNER;
        int left=(int)Math.round(anchor[0])-(int)Math.floor(icon.anchorX()*scale);
        int cy=(int)Math.round(anchor[1]);
        int top=cy-(int)Math.floor(icon.anchorY()*scale);
        boolean down=inverted(icon,cy,scale);
        int row=Math.floorDiv(py-(down?cy:top),scale);
        if (down) row=icon.rows().length-1-row;
        return icon.at(Math.floorDiv(px-left,scale),row)!='.';
    }

    private static MapRaster.Scene markers(MapRaster.Camera c, MapRaster.Scene scene, double dx, double dz) {
        if (scene.markers().isEmpty()) return scene;
        var local=new ArrayList<MapRaster.Marker>(scene.markers().size());
        for (var m:scene.markers()) {
            double x=c.centerX()+offset(c,m.x()-c.centerX())+dx;
            double z=c.centerZ()+offset(c,m.z()-c.centerZ())+dz;
            local.add(new MapRaster.Marker(x,z,m.color(),m.shape(),m.heading()));
        }
        return new MapRaster.Scene(scene.points(),local);
    }

    private static MapIcons.Sprite locator(MapRaster.Marker.Shape shape) {
        return switch(shape) {
            case WAYPOINT -> MapIcons.BANNER;
            case SPAWN -> MapIcons.POINT;
            case OTHER -> MapIcons.PIN;
            default -> null;
        };
    }

    // Place the map's locators once, after relief and wrapped strips. A
    // sea-level depth test can bury a visible spawn under a mountain or
    // leave fragments of a hidden player's sprite outside the silhouette.
    static int[] render(int size, MapRaster.Camera c, MapRaster.Scene scene) {
        return render(size,c,scene,null);
    }

    static int[] render(int size, MapRaster.Camera c, MapRaster.Scene scene, int[] reuse) {
        return render(size,c,scene,reuse,null);
    }

    static int[] render(int size, MapRaster.Camera c, MapRaster.Scene scene, int[] reuse, GlobeChart chart) {
        var markers=scene.markers();
        if (markers.size()>512) return MapRaster.render(size,c,scene,reuse); // preserve the renderer limit
        ArrayList<MapRaster.Marker> other=null;
        for (int i=0;i<markers.size();i++) {
            var m=markers.get(i);
            if (locator(m.shape())!=null) {
                if (other==null) other=new ArrayList<>(markers.subList(0,i));
                continue;
            }
            if (!c.regional()) {
                double x=offset(c,m.x()), z=offset(c,m.z());
                if (x!=m.x() || z!=m.z()) {
                    if (other==null) other=new ArrayList<>(markers.subList(0,i));
                    m=new MapRaster.Marker(x,z,m.color(),m.shape(),m.heading());
                }
            }
            if (other!=null) other.add(m);
        }
        if (other==null) return terrain(size,c,scene,reuse,chart);
        int[] pixels=terrain(size,c,new MapRaster.Scene(scene.points(),other),reuse,chart);
        int scale=markerScale(size,c);
        for (var m:markers) {
            var icon=locator(m.shape());
            if (icon==null) continue;
            var p=screen(size,c,m.x(),m.z(),chart);
            if (p[3]<=0) continue;
            stamp(size,pixels,null,icon,p,scale,m.color());
        }
        return pixels;
    }

    // Share clipping, inversion and opaque spans between painting and picking.
    private static boolean stamp(int size,int[] pixels,java.util.BitSet covered,
                                 MapIcons.Sprite icon,double[] p,int scale,int tint) {
        boolean visible=false;
        // Match MapRaster's whole-texel sprite origin, including half-texel anchors.
        int left=(int)Math.round(p[0])-(int)Math.floor(icon.anchorX()*scale);
        int cy=(int)Math.round(p[1]);
        int top=cy-(int)Math.floor(icon.anchorY()*scale);
        // Point back at the same anchor from below when a foot-anchored
        // sprite would leave less than half of its height above the rim.
        boolean down=inverted(icon,cy,scale);
        for (int y=0;y<icon.rows().length;y++) for (int x=0;x<icon.rows()[y].length();x++) {
            int color=MapIcons.tone(icon.at(x,y),tint);
            if (color==0) continue;
            int x0=Math.max(0,left+x*scale), x1=Math.min(size,left+(x+1)*scale);
            if (x1<=x0) continue;
            int start=down?cy+(icon.rows().length-1-y)*scale:top+y*scale;
            int end=Math.min(size,start+scale);
            for (int row=Math.max(0,start);row<end;row++) {
                int from=row*size+x0, to=row*size+x1;
                if (covered==null) java.util.Arrays.fill(pixels,from,to,color);
                else {
                    if (!visible && covered.nextClearBit(from)<to) visible=true;
                    covered.set(from,to);
                }
            }
        }
        return visible;
    }

    /** Keep the server's original sample coordinates, LOD footprints and exploration counts.
     *  Only render an opposite strip when the current packet actually contains ground there. */
    private static int[] terrain(int size, MapRaster.Camera c, MapRaster.Scene scene, int[] reuse, GlobeChart chart) {
        if (MapRaster.chartCompatible(c,chart)) return MapRaster.renderGlobe(size,c,scene,reuse,chart);
        if (!c.regional() || !wraps(c)) return MapRaster.render(size,c,scene,reuse);
        var local=markers(c,scene,0,0);
        double edge=c.side()*.5, half=c.span()*.5;
        boolean crossX=Math.abs(c.centerX())+half>edge, crossZ=Math.abs(c.centerZ())+half>edge;
        if ((!crossX && !crossZ) || scene.points().isEmpty()) return MapRaster.render(size,c,local,reuse);
        // All presets tile exactly. Only an antipodal cell split across both image edges
        // needs more than one copy. The on-wire survey limit stays at 4096 distinct cells.
        if (c.side()%32==0 && c.side()%(16<<c.level())==0)
            return MapRaster.renderPlanet(size,c,new MapRaster.Scene(visibleCells(c,scene.points()),local.markers()),reuse);
        // A custom side can end partway through a LOD cell. Translating that cell by one
        // world would snap it to another grid. Clip the original grid at the seam instead.
        int[] pixels=MapRaster.render(size,c,local,reuse);
        double dx=-Math.copySign(c.side(),c.centerX()), dz=-Math.copySign(c.side(),c.centerZ());
        int cutX=cut(c.centerX(),c,size), cutZ=cut(c.centerZ(),c,size);
        for (int tile=1;tile<=3;tile++) {
            boolean x=(tile&1)!=0, z=(tile&2)!=0;
            if ((x&&!crossX) || (z&&!crossZ)) continue;
            int x0=crossX && x==(dx<0)?cutX:0, x1=crossX && x!=(dx<0)?cutX:size;
            int z0=crossZ && z==(dz<0)?cutZ:0, z1=crossZ && z!=(dz<0)?cutZ:size;
            if (x1<=x0 || z1<=z0) continue;
            double sx=x?dx:0, sz=z?dz:0;
            var other=new MapRaster.Camera(true,c.yaw(),c.pitch(),c.zoom(),c.centerX()+sx,c.centerZ()+sz,
                    c.span(),c.side(),c.sea(),c.layer(),c.style(),c.level(),c.surface());
            if (!hasSamples(other,scene)) continue;
            int[] part=MapRaster.render(size,other,markers(c,scene,sx,sz));
            for (int row=z0;row<z1;row++) System.arraycopy(part,row*size+x0,pixels,row*size+x0,x1-x0);
        }
        return pixels;
    }

    static List<AtlasStore.Cell> visibleCells(MapRaster.Camera c,List<AtlasStore.Cell> points) {
        int period=c.side()/16, group=1<<c.level();
        double x=c.centerX()/16, z=c.centerZ()/16, half=c.span()/32;
        var out=new ArrayList<AtlasStore.Cell>(points.size());
        for (var cell:points) {
            var s=cell.sample();
            int width=cell.explored()==(long)group*group?group:1;
            int x0=s.chunkX()-Math.floorMod(s.chunkX()+period/2,width);
            int z0=s.chunkZ()-Math.floorMod(s.chunkZ()+period/2,width);
            // Inclusive ranges of copies intersecting the viewport, in units of whole planets.
            int minX=(int)Math.floor((x-half-x0-width)/period)+1, maxX=(int)Math.ceil((x+half-x0)/period)-1;
            int minZ=(int)Math.floor((z-half-z0-width)/period)+1, maxZ=(int)Math.ceil((z+half-z0)/period)-1;
            for (int i=minX;i<=maxX;i++) for (int j=minZ;j<=maxZ;j++) {
                if (i==0 && j==0) {out.add(cell);continue;}
                var copy=new AtlasSample(s.chunkX()+i*period,s.chunkZ()+j*period,s.height(),s.floor(),
                        s.color(),s.biomeColor(),s.biome(),s.temperature(),s.precipitation(),s.age(),s.uplift(),
                        s.flow(),s.basin(),s.plate(),s.sediment(),s.currentX(),s.currentZ(),s.province(),s.boundary(),s.flags());
                out.add(new AtlasStore.Cell(copy,cell.explored()));
            }
        }
        return out;
    }

    private static int cut(double center, MapRaster.Camera c, int size) {
        double seam=Math.copySign(c.side()*.5,center);
        return Math.clamp((int)Math.ceil(((seam-center)/c.span()+.5)*size-.5),0,size);
    }

    private static boolean hasSamples(MapRaster.Camera c, MapRaster.Scene scene) {
        double reach=c.span()*.5+(16L<<c.level());
        for (var cell:scene.points()) {
            var s=cell.sample();
            if (Math.abs(s.chunkX()*16.0-c.centerX())<reach && Math.abs(s.chunkZ()*16.0-c.centerZ())<reach) return true;
        }
        return false;
    }
}
