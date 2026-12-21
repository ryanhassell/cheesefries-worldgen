package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.fabric.RealisticWorldgen;

/**
 * A single 576 KiB satellite sheet. In the flat view we paint the entire packet once
 * in its own world coordinates. Panning and zooming then just change the blit rectangle.
 * On the globe the weather must rotate with the terrain, so the same worker prepares
 * both projections. Never attach a late projection to a different camera.
 */
final class PlanetAtmosphereLayer implements AutoCloseable {
    private static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_sky");
    private static final int SIZE=384;
    private PlanetTexture sheet;
    private Frame shown;
    record Frame(AtmosphereMapPackets.State data, MapRaster.Camera camera, long received, int[] pixels) {
        boolean aligned(MapRaster.Camera view) {
            return camera.regional() ? view.regional() : camera.equals(view);
        }
    }

    static double offset(MapRaster.Camera view,double distance) {
        return view.surface().wrapsX()&&view.surface().latitudeLongitude()?Math.IEEEremainder(distance,view.side()):distance;
    }

    static boolean visible(AtmosphereMapPackets.State data,MapRaster.Camera view,long received,long now) {
        return data!=null && view!=null && now-received<15_000_000_000L &&
                PlanetMapCloudOverlayPolicy.visible(view.regional(),
                        data.centerX()+offset(view,view.centerX()-data.centerX()),
                        data.centerZ()+offset(view,view.centerZ()-data.centerZ()),view.span(),data);
    }

    static Frame paint(MapRaster.Camera view, AtmosphereMapPackets.State data, long received) {
        var area=view.regional()?new MapRaster.Camera(true,view.yaw(),view.pitch(),view.zoom(),
                data.centerX(),data.centerZ(),data.span(),view.side(),view.sea(),view.layer(),
                view.style(),view.level(),view.surface()):view;
        int[] pixels=new int[SIZE*SIZE];
        PlanetWeatherRaster.paint(pixels,SIZE,area,data);
        return new Frame(data,area,received,MapFramePolicy.nativePixels(pixels));
    }

    boolean current(MapRaster.Camera view,AtmosphereMapPackets.State data) {
        return shown!=null && shown.data==data && shown.aligned(view);
    }

    void upload(TextureManager manager,Frame frame) {
        if(sheet==null) sheet=new PlanetTexture(manager,ID,"Planet atmosphere",SIZE,SIZE);
        sheet.getPixels().getPixelBytes().order(java.nio.ByteOrder.nativeOrder()).asIntBuffer().put(frame.pixels);
        sheet.upload();
        shown=frame;
    }

    Frame draw(GuiGraphicsExtractor g,MapRaster.Camera view,int x,int y,int size,long now) {
        if(shown==null||!shown.aligned(view)||!visible(shown.data,view,shown.received,now)) return null;
        int w=size,h=size,originX=x,originY=y;
        if(view.regional()) {
            var data=shown.data;
            double ratio=size/view.span(),span=data.span()*ratio;
            double left=offset(view,data.centerX()-view.centerX())*ratio+(size-span)*.5;
            double top=offset(view,data.centerZ()-view.centerZ())*ratio+(size-span)*.5;
            int dx=(int)Math.round(left),dy=(int)Math.round(top);
            w=(int)Math.round(left+span)-dx;
            h=(int)Math.round(top+span)-dy;
            x+=dx;
            y+=dy;
        }
        if(view.regional()&&view.surface().latitudeLongitude()&&view.surface().wrapsX()&&shown.data.span()==view.side()) {
            // Tile the complete field at a torus seam. GUI scissoring clips the copies.
            for(int ix=x-w;ix<originX+size;ix+=w) {
                if(ix+w<=originX) continue;
                for(int iy=y-h;iy<originY+size;iy+=h)
                    if(iy+h>originY) g.blit(GuiPipeline.TEXTURED,ID,ix,iy,0,0,w,h,SIZE,SIZE,SIZE,SIZE);
            }
        } else g.blit(GuiPipeline.TEXTURED,ID,x,y,0,0,w,h,SIZE,SIZE,SIZE,SIZE);
        return shown;
    }

    @Override public void close() {
        if(sheet!=null) sheet.close();
        sheet=null;
        shown=null;
    }
}
