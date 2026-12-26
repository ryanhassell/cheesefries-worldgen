package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A single 576 KiB satellite sheet. In the flat view we paint the entire packet once
 * in its own world coordinates. Panning and zooming then just change the blit rectangle.
 * On the globe the weather must rotate with the terrain, so the same worker prepares
 * both projections. Never attach a late projection to a different camera.
 */
final class PlanetAtmosphereLayer implements AutoCloseable {
    private static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"atlas_sky");
    private static final int SIZE=384;
    private static final long STALE_TICKS=300;
    private static final long STALE_NS=STALE_TICKS*50_000_000L;
    private PlanetTexture sheet;
    private Frame shown;
    // The terrain and forecast futures can both hold completed frames. Hand
    // back at most one buffer, only after its native texture copy has finished.
    private final AtomicReference<Frame> spare=new AtomicReference<>();
    record Reading(AtmosphereMapPackets.State data,long received) {}
    // One extra packet, never a second texture. A regional response must not erase the last globe.
    private volatile Reading latest,overview;
    private volatile boolean returningToDetail;

    AtmosphereMapPackets.State latest() {
        var last=latest;
        return last==null?null:last.data;
    }

    void receive(AtmosphereMapPackets.State data,MapProjection.Surface surface,long now) {
        var next=new Reading(data,now);
        if(whole(data,surface)) overview=next;
        else if(overview!=null&&expiredBy(overview.data,data)) overview=null;
        if(shown!=null&&expiredBy(shown.data,data)) shown=null;
        returningToDetail=false;
        latest=next;
    }

    // A sleep jump advances the target before the simulation catches up.
    // A later answer can then advance the actual observation at the same
    // target tick. Apply the same 15 s lifetime to both clocks, in addition
    // to the wall-time limit. A newly received held answer is still usable.
    private static boolean expiredBy(AtmosphereMapPackets.State old,AtmosphereMapPackets.State next) {
        if(!old.dimension().equals(next.dimension())) return true;
        long elapsed=next.weatherTick()-old.weatherTick();
        return elapsed>=STALE_TICKS||elapsed+old.ageTicks()-next.ageTicks()>=STALE_TICKS;
    }

    void reset() {
        latest=null;overview=null;shown=null;returningToDetail=false;
        spare.set(null);
    }

    // Only the render thread makes a request. Keep the choice stable while a raster is in flight,
    // including when the pointer crosses the coverage edge again before the upload completes.
    Reading request(MapRaster.Camera view,long now) {
        var selected=select(view,now);
        if(view.regional()) returningToDetail=selected!=null&&selected==overview&&selected!=latest;
        return selected;
    }

    Reading select(MapRaster.Camera view,long now) {
        var last=latest;
        if(last==null||view==null) return null;
        var full=overview;
        boolean local=visible(last.data,view,last.received,now);
        if(full==null||full==last||!full.data.dimension().equals(last.data.dimension())
                ||!visible(full.data,view,full.received,now)) return local?last:null;
        if(!local) return full;
        // A sliver of a local sheet must not replace a fresh full view. After a hand-off,
        // wait for a small inset before switching back to avoid repainting at every edge crossing.
        return covers(view,last.data,returningToDetail)?last:full;
    }

    private static boolean covers(MapRaster.Camera view,AtmosphereMapPackets.State data,boolean returning) {
        if(view.surface().bordered()) {
            // A bounded camera can pan to the last block. Blank space beyond the
            // planet needs no weather texels, even with the return-to-detail inset.
            double half=view.side()*.5, reach=view.span()*.5+(returning?view.span()/64:0);
            double radius=data.span()*.5;
            return data.centerX()-radius<=Math.max(-half,view.centerX()-reach)
                    &&data.centerX()+radius>=Math.min(half,view.centerX()+reach)
                    &&data.centerZ()-radius<=Math.max(-half,view.centerZ()-reach)
                    &&data.centerZ()+radius>=Math.min(half,view.centerZ()+reach);
        }
        double margin=(data.span()-view.span())*.5-(returning?view.span()/64:0);
        return margin>=0&&Math.abs(offset(view,view.centerX()-data.centerX()))<=margin
                &&Math.abs(offset(view,view.centerZ()-data.centerZ()))<=margin;
    }

    private static boolean whole(AtmosphereMapPackets.State data,MapProjection.Surface surface) {
        return data.span()==surface.side()&&(surface.wrapsX()||data.centerX()==0)
                &&(surface.wrapsZ()||data.centerZ()==0);
    }

    record Frame(AtmosphereMapPackets.State data, MapRaster.Camera camera, long received, int[] pixels,
                 PlanetWeatherRaster.Sampler field) {
        Frame(AtmosphereMapPackets.State data,MapRaster.Camera camera,long received,int[] pixels) {
            this(data,camera,received,pixels,null);
        }

        String describe(double x,double z,String localPhase) {
            var reading=field==null?null:field.inspect(camera,x,z);
            if(reading==null) return null;
            int pct=Math.round(Math.max(reading.low,reading.high)*100);
            int precip=Math.round(reading.rate*255);
            if(precip<7&&!localPhase.isEmpty()) return localPhase+"   "+pct+"% cloud";
            if(precip<7) return pct<5?"Clear sky":(reading.high>reading.low?"High cloud  ":"Low cloud  ")+pct+"%";
            String phase=switch(reading.phase()) {
                case AtmosphereMapPackets.SNOW -> "snow";
                case AtmosphereMapPackets.RAIN -> "rain";
                default -> "mix";
            };
            if(!localPhase.isEmpty()&&!localPhase.equalsIgnoreCase(phase)) return localPhase+"   "+pct+"% cloud";
            return (precip>193?"Heavy ":precip<78?"Light ":"Steady ")+phase+"   "+pct+"% cloud";
        }

        boolean aligned(MapRaster.Camera view) {
            return camera.regional() ? view.regional()&&camera.surface().equals(view.surface()) : camera.equals(view);
        }
    }

    static double offset(MapRaster.Camera view,double distance) {
        return view.surface().wrapsX()&&view.surface().latitudeLongitude()?Math.IEEEremainder(distance,view.side()):distance;
    }

    static boolean visible(AtmosphereMapPackets.State data,MapRaster.Camera view,long received,long now) {
        if(data==null||view==null||now-received>=STALE_NS||data.span()>view.side()
                ||!view.surface().latitudeLongitude()) return false;
        if(!view.regional()) return whole(data,view.surface());
        return PlanetMapCloudOverlayPolicy.overlaps(
                data.centerX()+offset(view,view.centerX()-data.centerX()),
                data.centerZ()+offset(view,view.centerZ()-data.centerZ()),view.span(),data);
    }

    static Frame paint(MapRaster.Camera view, AtmosphereMapPackets.State data, long received) {
        return paint(view,data,received,new int[SIZE*SIZE],null);
    }

    Frame prepare(MapRaster.Camera view, AtmosphereMapPackets.State data, long received) {
        var previous=spare.getAndSet(null);
        if(previous==null || previous.pixels==null) return paint(view,data,received);
        // Only the transfer pixels change. The displayed sampler may still be
        // answering hover queries while the worker paints the next pose.
        Arrays.fill(previous.pixels,0);
        return paint(view,data,received,previous.pixels,previous.field);
    }

    private static Frame paint(MapRaster.Camera view, AtmosphereMapPackets.State data, long received, int[] pixels,
                               PlanetWeatherRaster.Sampler previous) {
        var area=view.regional()?new MapRaster.Camera(true,view.yaw(),view.pitch(),view.zoom(),
                data.centerX(),data.centerZ(),data.span(),view.side(),view.sea(),view.layer(),
                view.style(),view.level(),view.surface()):view;
        var field=PlanetWeatherRaster.paintSheet(pixels,SIZE,area,data,previous);
        return new Frame(data,area,received,MapFramePolicy.nativePixels(pixels),field);
    }

    // Render thread only. Let the worker compare identity without reading the texture owner.
    AtmosphereMapPackets.State displayedAt(MapRaster.Camera view) {
        return shown!=null&&shown.aligned(view)?shown.data:null;
    }

    boolean current(MapRaster.Camera view,AtmosphereMapPackets.State data) {
        return data!=null&&displayedAt(view)==data;
    }

    // Select at paint time, including the first reply or a replacement during terrain work.
    // The upload still checks packet identity, expiry and the exact displayed pose.
    Reading terrainReading(MapRaster.Camera view,MapRaster.Camera prior,String dimension,
                           AtmosphereMapPackets.State displayed,long now) {
        // Once in detail, zoom and pan reuse the world-space sheet. Leave
        // ordinary packet refreshes there to the independent forecast slot.
        if(view.regional()&&(prior==null||prior.regional())) return null;
        var reading=select(view,now);
        return reading!=null&&reading.data!=displayed&&dimension.equals(reading.data.dimension())?reading:null;
    }

    boolean holdForReplacement(Frame candidate,MapRaster.Camera held,MapRaster.Camera goal,long now) {
        if(candidate==null||candidate.data==latest()||shown==null||held==null||!shown.aligned(held)
                ||!visible(shown.data,held,shown.received,now)) return false;
        var next=select(candidate.camera,now);
        if(next==null||next.data==candidate.data||!next.data.dimension().equals(shown.data.dimension())) return false;
        // A newer packet alone need not cost an entire turn. At fixed zoom
        // the completed pair can advance the globe with the same observation.
        // Keep the normal hold across zoom transitions and invalid handoffs.
        return goal.regional()||goal.zoom()!=candidate.camera.zoom()||held.zoom()!=candidate.camera.zoom()
                ||!uploadable(candidate,candidate.camera,held,now);
    }

    boolean uploadable(Frame candidate,MapRaster.Camera target,MapRaster.Camera held,long now) {
        if(!candidate.aligned(target)||current(target,candidate.data)) return false;
        var selected=select(target,now);
        if(selected==null) return false;
        if(selected.data==candidate.data) return selected.received==candidate.received;

        // A packet arrived between painting and upload. A terrain advance can
        // still use its matching globe sheet without losing the weather until
        // the next job. Never replace a forecast on the same pose this way.
        if(shown==null||held==null||held.regional()||target.regional()||held.surface()!=target.surface()
                ||!shown.aligned(held)||candidate.aligned(held)) return false;
        if(candidate.received>=selected.received||candidate.data.weatherTick()>selected.data.weatherTick()
                ||expiredBy(candidate.data,selected.data)||!visible(candidate.data,target,candidate.received,now))
            return false;

        // Keep the displayed observation or a newer one, with its original
        // receive time. A held answer must not rewind the observation clock.
        if(candidate.data==shown.data) return candidate.received==shown.received;
        long elapsed=candidate.data.weatherTick()-shown.data.weatherTick();
        return candidate.received>shown.received&&candidate.data.dimension().equals(shown.data.dimension())
                &&elapsed>=0&&elapsed+shown.data.ageTicks()>=candidate.data.ageTicks();
    }

    void upload(TextureManager manager,Frame frame) {
        if(sheet==null) sheet=new PlanetTexture(manager,ID,"Planet atmosphere",SIZE,SIZE);
        sheet.getPixels().getPixelBytes().order(java.nio.ByteOrder.nativeOrder()).asIntBuffer().put(frame.pixels);
        sheet.upload();
        uploaded(frame);
    }

    // Consume the upload. Drawing and hovering use the sampler, never its transfer pixels.
    void uploaded(Frame frame) {
        shown=new Frame(frame.data,frame.camera,frame.received,null,frame.field);
        spare.set(frame);
    }

    Frame draw(GuiGraphicsExtractor g,MapRaster.Camera view,int x,int y,int size,long now) {
        if(shown==null||!shown.aligned(view)||!visible(shown.data,view,shown.received,now)) return null;
        if(!view.regional()) {
            g.blit(GuiPipeline.TEXTURED,ID,x,y,0,0,size,size,SIZE,SIZE,SIZE,SIZE);
            return shown;
        }
        var data=shown.data;
        double range=view.span()/data.span();
        double u=start(view,view.centerX()-data.centerX(),data.span());
        double v=start(view,view.centerZ()-data.centerZ(),data.span());
        tile(g,x,y,size,u,v,range);
        if(view.surface().wrapsX()) {
            // At most one neighbour on each axis. Partial sheets repeat only after a whole world.
            double period=(double)view.side()/data.span();
            double du=u<0?period:-period,dv=v<0?period:-period;
            boolean acrossX=u+du<1&&u+du+range>0,acrossZ=v+dv<1&&v+dv+range>0;
            if(acrossX) tile(g,x,y,size,u+du,v,range);
            if(acrossZ) tile(g,x,y,size,u,v+dv,range);
            if(acrossX&&acrossZ) tile(g,x,y,size,u+du,v+dv,range);
        }
        return shown;
    }

    // Work in sheet coordinates. The pointer stays tied to its terrain point even at fractional zoom.
    static double start(MapRaster.Camera view,double distance,int span) {
        return .5+(offset(view,distance)-view.span()*.5)/span;
    }

    private static void tile(GuiGraphicsExtractor g,int x,int y,int size,double u,double v,double range) {
        if(u>=0&&v>=0&&u+range<=1&&v+range<=1) {
            // Normal case is one cropped blit. No matrix, allocation or off-screen geometry.
            g.blit(ID,x,y,x+size,y+size,(float)u,(float)(u+range),(float)v,(float)(v+range));
            return;
        }
        double u0=Math.max(0,u),v0=Math.max(0,v),u1=Math.min(1,u+range),v1=Math.min(1,v+range);
        if(u1<=u0||v1<=v0) return;
        var pose=g.pose();
        pose.pushMatrix();
        pose.translate((float)(x+(u0-u)*size/range),(float)(y+(v0-v)*size/range));
        pose.scale((float)((u1-u0)/range),(float)((v1-v0)/range));
        g.blit(ID,0,0,size,size,(float)u0,(float)u1,(float)v0,(float)v1);
        pose.popMatrix();
    }

    @Override public void close() {
        if(sheet!=null) sheet.close();
        sheet=null;
        reset();
    }
}
