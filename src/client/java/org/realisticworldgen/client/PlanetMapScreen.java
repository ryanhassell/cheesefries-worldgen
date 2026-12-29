package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.core.registries.Registries;
import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.sdl.SDLGamepad;
import org.lwjgl.sdl.SDLStdinc;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.season.SeasonClientField;
import org.realisticworldgen.fabric.*;
import java.util.*;
import java.util.concurrent.*;

/** Server-fed survey viewer. Rendering has no dependency on PlanetModel or the world seed.
 *
 *  The camera lives in {@link MapCamera}; this class only turns input into camera calls, keeps the atlas view
 *  requested at the level of detail the camera needs, and uploads one fixed-size texture prepared off-thread. */
public final class PlanetMapScreen extends Screen {
    /** Terrain GPU budget (additional 576 KiB for the sky): one RGBA texture, at most 1024 x 1024 (4 MiB), whatever the planet size. */
    public static final int MAX_TEXTURE=MapRaster.MAX_TEXTURE;
    private static final Identifier TEXTURE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"planet_map");
    /** Recent complete views, bounded to 12 views and 16,384 points (a few MiB), shared across openings and cleared on disconnect. */
    static final BoundedCache<String,AtlasPackets.View> VIEWS=new BoundedCache<>(12,16384,v->Math.max(1,v.points().size()));
    // A public chart can arrive while the map is closed. Keep its request tied to
    // the originating dimension, and never recycle its token on reconnect.
    private static final ChartRequests charts=new ChartRequests();
    static void clearCharts() {charts.clear();WaypointFile.clearParsed();AtlasLettering.WIDTHS.clear();}
    static void cancelChartRequests() {charts.cancelPending();}
    static void receiveChart(GlobeChartPackets.Reply reply) {charts.receive(reply);}

    static final class ChartRequests {
        private record Slot(int token,GlobeChart chart,long sentAt) {}
        private final LinkedHashMap<String,Slot> slots=new LinkedHashMap<>(4,.75f,true);
        private int token;

        // A rejected worker submission or failed build has no reply. Retry only a known
        // planet, keeping the original token so a slow first answer still completes it.
        GlobeChartPackets.Request request(String dimension,long now,boolean planet,java.util.function.BooleanSupplier available) {
            var old=slots.get(dimension);
            if(old!=null&&(old.chart()!=null||!planet||now-old.sentAt()<15_000_000_000L)) return null;
            if(!available.getAsBoolean()) return null;
            if(old==null&&slots.size()>=4) slots.pollFirstEntry();
            int next=old==null?++token:old.token();
            slots.put(dimension,new Slot(next,null,now));
            return new GlobeChartPackets.Request(next);
        }

        void receive(GlobeChartPackets.Reply reply) {
            for(var entry:slots.entrySet()) {
                var slot=entry.getValue();
                if(slot.token()==reply.token()&&slot.chart()==null) {
                    entry.setValue(new Slot(reply.token(),reply.chart(),slot.sentAt()));
                    return;
                }
            }
        }

        GlobeChart get(String dimension) {
            var slot=slots.get(dimension);
            return slot==null?null:slot.chart();
        }
        void cancelPending() {slots.values().removeIf(slot->slot.chart()==null);}
        void clear() {slots.clear();}
    }

    public record FrameStats(int frames,long openToFirstFrameNanos,long maxRasterNanos,long maxUploadNanos,long lastRasterNanos) {}
    private final Screen parent;
    private final MapPreferences preferences=new MapPreferences();
    private static ExecutorService newWorker() {
        return Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"planet-map-mesh");t.setDaemon(true);return t;});
    }
    private ExecutorService worker=newWorker();
    private final long opened=System.nanoTime();
    private PlanetTexture texture;
    private int textureSize;
    private CompletableFuture<RenderedFrame> frame;
    private int[] sparePixels;
    private MapRaster.Camera shownCamera;
    // An upload can advance shownCamera between draws. Pick and pin against the last visible view.
    private MapRaster.Camera drawnCamera,drawnBitmap;
    private int drawnRevision;
    // Keep the geometry paired with each camera. The next relief may be queued
    // or uploaded while clicks still belong to the previous visible texture.
    private GlobeChart chart,uploadedChart,drawnChart;
    private MapFramePolicy.Source uploaded;
    private int revision;
    private final MapFramePolicy.RotationPace rotationPace=new MapFramePolicy.RotationPace();
    private final GlobeSpin spin=new GlobeSpin();
    private final MapFramePolicy.StepMotion instantMotion=new MapFramePolicy.StepMotion();
    private final MapFramePolicy.StepMotion snappedMotion=new MapFramePolicy.StepMotion();
    private final MapFramePolicy.PendingPreview pendingPreview=new MapFramePolicy.PendingPreview();
    private final MapFramePolicy.ZoomFinish zoomFinish=new MapFramePolicy.ZoomFinish();
    private long lastUpload, retryAfter, lastStickMotion;
    private record RenderedFrame(int[] pixels,int size,MapFramePolicy.Source source,long elapsed,PlanetAtmosphereLayer.Frame atmosphere,GlobeChart chart,MapRaster.Marker player) {}
    private MapCamera camera=new MapCamera(MapProjection.bounded(16384));
    private AtlasPackets.View view,terrain;
    // The worker checks packet identity before painting a queued sheet. All other inputs are captured.
    private final MapAtlasPages incoming=new MapAtlasPages();
    private int expectedPage;
    static final MapAtlasReopen REOPEN=new MapAtlasReopen();
    // Settings can temporarily hide a map that still holds an uploaded page.
    private static long grantRevision;
    private long seenGrants=grantRevision;
    static void forgetSurvey(PlanetMapScreen visible) {
        VIEWS.clear();
        REOPEN.clear();
        grantRevision++;
        if(visible!=null) visible.checkGrants();
    }
    private void checkGrants() {
        if(seenGrants==grantRevision) return;
        seenGrants=grantRevision;
        token++;
        pendingKeys.clear();
        checking=null;
        requestedWindow=null;
        requestedKey=shownKey=candidateKey=null;
        incoming.begin(null);
        view=terrain=null;
        // Even a discarded job can finish planning stamps. Keep those
        // anchors with the retired survey, reusing only the loaded sheets.
        if(ink!=null) ink=new AtlasInk(minecraft.getResourceManager());
        invalidateAccess();
    }
    private AtlasPackets.Check checking;
    private final Map<Integer,String> pendingKeys=new HashMap<>();
    private String shownKey,requestedKey,candidateKey;
    private MapSurveyWindow requestedWindow;
    private MapRaster.Layer layer=MapRaster.Layer.RELIEF;
    private boolean dirty=true,closed,rendered,dragging;
    private int requestMode=AtlasPackets.VIEW;
    private static final PlanetMapCloudOverlayPolicy.RequestGate STORM_REQUESTS=new PlanetMapCloudOverlayPolicy.RequestGate();
    private long candidateSince,lastFrame,lastUpdate=System.nanoTime();
    private int stormRequestX=Integer.MIN_VALUE,stormRequestZ=Integer.MIN_VALUE,stormRequestSpan=-1;
    // A reopened screen must not accept late pages or weather packets from the previous screen's token sequence.
    private final PlanetMapCloudOverlayPolicy.Replies stormReplies=
            new PlanetMapCloudOverlayPolicy.Replies(ThreadLocalRandom.current().nextInt(1,1_000_000_000));
    private int token=ThreadLocalRandom.current().nextInt(1,1_000_000_000),
            mapX,mapY,mapSize,frames;
    private long firstFrame,maxRaster,maxUpload,lastRaster;
    private final PlanetMapClimate climate = PlanetMapClimate.live();
    private String localWind = "";
    private double cursorX=-1,cursorY=-1;
    private byte[] previousButtons;
    private Button layerButton,globeButton,mapButton;
    private boolean cubeFaceLabels;
    private WaypointFile waypointFile;
    private List<Waypoints.Waypoint> waypoints;
    private final List<String> statusLines=new ArrayList<>();
    private final boolean pocket;
    private static final Identifier PAW=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/gui/atlas_paw.png");
    private WildlifeMap.Sighting highlight,hovered;
    private final AtlasWildlife.Paws paws=new AtlasWildlife.Paws();
    private final AtlasPlaces.Index placeIndex=new AtlasPlaces.Index();
    void highlight(WildlifeMap.Sighting location) {highlight=location;}
    private final AtlasMinerals minerals=new AtlasMinerals();
    void charts(java.util.List<org.realisticworldgen.fabric.AtlasProspects.Mark> marks) {minerals.bind(marks);}
    private AtlasBook book;
    private int keyPage;
    private AtlasLettering lettering;
    private AtlasInk ink;
    private final AtlasShores shorelines=new AtlasShores();
    private double inkX,inkZ;
    private MapRaster.Marker printedPlayer;
    public PlanetMapScreen(Screen parent) {this(parent,false);}
    PlanetMapScreen(ProspectorGuideScreen guide, ProspectingSites.Site site) {
        this(guide,true);
        minerals.revisit(site);
    }
    public PlanetMapScreen(Screen parent,boolean pocket) {
        super(Component.translatable(pocket?"item.realistic_worldgen.atlas":"gui.realistic_worldgen.map"));
        this.parent=parent;
        this.pocket=pocket;
    }
    @Override protected void init() {
        cancelGlobeGesture();
        pickedCamera=null;
        // A resize can move the map without replacing its texture. Wait for
        // the first draw in this layout before allowing a waypoint removal.
        drawnRevision=-1;
        if(lettering!=null) {lettering.cancel();lettering.clear();}
        if(waypoints==null) {
            if(minecraft.level!=null) {
                var field=SeasonClientField.windowFor(minecraft.level.dimension().identifier());
                camera=pocket?MapAtlasPages.openingCamera(camera,field,REOPEN,dimension())
                        :MapAtlasPages.openingCamera(camera,field);
            }
            waypointFile=WaypointFile.open(minecraft);
            lettering=new AtlasLettering(waypointFile,dimension());
            waypoints=waypointFile.points();
            if(pocket) {
                camera.setMode(MapCamera.Mode.REGION,false);
                openPage();
            } else focusGlobeOnce();
        }
        if(pocket) {
            if(ink==null) ink=new AtlasInk(minecraft.getResourceManager());
            book=AtlasBook.fit(width,height);
            mapX=book.x();mapY=book.y();mapSize=book.size();
        } else {
            mapY=42;int bottom=height-52;mapSize=Math.max(64,Math.min(bottom-mapY,width-190));mapX=Math.max(13,(width-164-mapSize)/2);
        }
        // The printed page and every overlay use the same integer GUI grid. Only a
        // page resize changes the allocation. Zooming changes the survey, never the pitch.
        if(pocket&&texture!=null&&textureSize!=mapSize) {
            texture.close();
            texture=null;
        }
        if(texture==null) {
            textureSize=pocket?mapSize:MapFramePolicy.resolution(minecraft.getWindow().getGuiScale()*mapSize);
            texture=pocket?PlanetTexture.page(minecraft.getTextureManager(),TEXTURE,textureSize)
                    :PlanetTexture.terrain(minecraft.getTextureManager(),TEXTURE,textureSize);
            invalidateAccess();
        }
        if(pocket) {
            dirty=true;
            if(requestedKey==null&&minecraft.level!=null) requestSurvey(System.nanoTime());
            return;
        }
        int sx=width-153;
        layerButton=button(layerLabel(),sx,40,140,this::cycleLayer,"gui.realistic_worldgen.map.tooltip.layer");
        globeButton=button(Component.translatable("gui.realistic_worldgen.map.globe").getString(),sx,63,68,
                ()->setView(MapCamera.Mode.GLOBE),"gui.realistic_worldgen.map.tooltip.globe");
        mapButton=button(Component.translatable("gui.realistic_worldgen.map.flat").getString(),sx+72,63,68,
                ()->setView(MapCamera.Mode.REGION),"gui.realistic_worldgen.map.tooltip.flat");
        cubeFaceLabels=view!=null&&view.topology()==2;
        String[] faces=cubeFaceLabels?new String[]{"+X","-X","+Y","-Y","+Z","-Z"}:MapProjection.FACE_NAMES;
        for(int face=0;face<6;face++) {
            final int selected=face;
            button(faces[face],sx+(face%3)*47,87+(face/3)*20,46,()->{camera.selectFace(selected,preferences.animate());dirty=true;},"gui.realistic_worldgen.map.tooltip.face").setHeight(18);
        }
        skyButton=control(skyLabel(),sx,129,80,2,this::toggleAtmosphere,"gui.realistic_worldgen.map.sky_tip");
        glowButton=control(glowLabel(),sx+84,129,56,-1,this::toggleGlow,"gui.realistic_worldgen.map.glow_tip");
        layoutSkyControls();
        int room=width-190,step=Math.min(83,(room-6)/4);
        int bx=(width-164-step*4)/2,by=height-32;
        String prefix="gui.realistic_worldgen.map.";
        control(Component.translatable(prefix+"near").getString(),bx,by,step-2,3,this::nearYou,prefix+"tooltip.near");
        control(Component.translatable(prefix+"waypoint").getString(),bx+step,by,step-2,4,this::addCenterWaypoint,prefix+"tooltip.waypoint");
        control(Component.translatable(prefix+"rebuild").getString(),bx+step*2,by,step-2,5,
                ()->requestMode=AtlasPackets.REBUILD,prefix+"tooltip.rebuild");
        control(Component.translatable(prefix+"settings").getString(),bx+step*3,by,step-2,6,this::openSettings,prefix+"tooltip.settings");
        control(Component.translatable("gui.done").getString(),sx,by,140,7,this::onClose,"gui.done");
        dirty=true;
    }
    private Button control(String text,int x,int y,int width,int slot,Runnable action,String tooltip) {
        var control=new GlobeDesk.Control(x,y,width,20,Component.literal(text),slot,()->{cancelGlobeGesture();action.run();});
        control.setTooltip(Tooltip.create(Component.translatable(tooltip)));
        return addRenderableWidget(control);
    }
    private Button button(String text,int x,int y,int width,Runnable action,String tooltip) {
        int slot=tooltip.endsWith(".globe")?0:tooltip.endsWith(".flat")?1:-1;
        return control(text,x,y,width,slot,action,tooltip);
    }
    private String layerLabel() {return Component.translatable(layer.translationKey()).getString();}
    /** An explicit mode choice remains idempotent while an eased transition is still in flight. */
    private void setView(MapCamera.Mode mode) {
        camera.setMode(mode,preferences.animate());
        dirty=true;
    }
    private boolean openingSettings;
    private void openSettings() {openingSettings=true;minecraft.gui.setScreen(new PlanetMapSettingsScreen(this,preferences,this::invalidateRaster));}
    /** Invalidate non-camera inputs while keeping the last complete texture on screen. */
    private void invalidateRaster() {revision++;dirty=true;}
    private void invalidateAccess() {
        shorelines.clear();
        placeIndex.clear();
        cancelGlobeGesture();
        revision++;
        drawnChart=uploadedChart=null;
        pickedCamera=null;
        rendered=false;shownCamera=null;drawnCamera=drawnBitmap=null;uploaded=null;dirty=true;
        // No mineral overlay runs while the replacement page is in flight.
        minerals.clearFrame();
        place=null;placeCard=null;
    }
    private void showView(AtlasPackets.View next,String key) {
        terrain=MapAtlasPages.raster(terrain,next);
        view=next;shownKey=key;dirty=true;
    }
    public void receive(AtlasPackets.View packet) {
        if(closed||packet.token()!=token||minecraft.level==null||!minecraft.level.dimension().identifier().toString().equals(packet.dimension())) return;
        if(packet.page()==0) {
            checking=null;
            expectedPage=0;
            // Revoke an old scientific or shared view as soon as the server announces changed access.
            if(view!=null&&(view.debug()!=packet.debug()||view.shared()!=packet.shared())) {
                VIEWS.clear();view=terrain=null;shownKey=null;invalidateAccess();
            }
            String priorKey=pendingKeys.get(packet.token());
            incoming.begin(view==null&&priorKey!=null?MapAtlasPages.comparison(VIEWS.get(priorKey),packet):view);
        }
        if(packet.page()!=expectedPage||incoming.size()+packet.points().size()>AtlasStore.MAX_POINTS) return;
        expectedPage++;
        if(pocket&&!packet.last()) {
            var filtered=MapAtlasPages.retainPlayers(view,packet);
            if(filtered!=view) showView(filtered,shownKey);
        }
        // Pocket ink classifies by ID, flags and height. Registry tints only
        // affect the globe, which keeps its own cache keys.
        var biomes=pocket?null:minecraft.level.registryAccess().lookupOrThrow(Registries.BIOME);
        for(var cell:packet.points()) {
            if(pocket) {incoming.add(cell);continue;}
            var sample=cell.sample();
            var biome=biomes.getValue(Identifier.parse(sample.biome()));
            if(biome!=null) sample=sample.withBiomeColor(0xff000000|((sample.flags()&AtlasSample.WATER)!=0?biome.getWaterColor():biome.getGrassColor(sample.chunkX()*16+8,sample.chunkZ()*16+8)));
            incoming.add(sample,cell.explored());
        }
        if(!packet.last()) return;
        // Only complete atlas pages replace the last complete map. Zooming must not briefly erase its terrain.
        commitSurvey(incoming.finish(view,packet));
    }
    void receiveUnchanged(AtlasPackets.Unchanged reply) {
        var packet=reply.header();
        if(closed||checking==null||packet.token()!=token||minecraft.level==null
                ||!minecraft.level.dimension().identifier().toString().equals(packet.dimension())) return;
        String key=pendingKeys.get(token);
        if(key==null) return;
        var complete=REOPEN.restore(checking,reply,VIEWS.get(key));
        if(complete==null) return; // No partial view. The normal retry sends a plain v2 request.
        checking=null;
        commitSurvey(complete);
    }
    private void commitSurvey(AtlasPackets.View complete) {
        if(view!=null&&(view.debug()!=complete.debug()||view.shared()!=complete.shared())) {
            VIEWS.clear();view=terrain=null;shownKey=null;invalidateAccess();
        }
        boolean first=view==null,topologyChanged=first||view.side()!=complete.side()||view.topology()!=complete.topology();
        String key=pendingKeys.remove(complete.token());
        // On a geometry correction, index the request using its actual window,
        // even if the camera has moved since the request.
        if(first&&pocket&&key!=null&&key.equals(requestedKey)&&requestedWindow!=null
                &&(camera.side()!=complete.side()||camera.surface().wrapsX()!=(complete.topology()==1)))
            key=requestedKey=requestedWindow.key(true,complete.dimension(),complete.side(),complete.topology()==1);
        // A late reply may populate the cache, but must not undo a newer cached selection.
        if(!topologyChanged&&key!=null&&!key.equals(candidateKey)&&!key.equals(shownKey)) {
            // The ground is no longer requested, but this is the latest accepted
            // server decision on which players and spawn may be shown.
            var refreshed=MapAtlasPages.withHeader(view,complete);
            if(refreshed!=null) showView(refreshed,shownKey);
            VIEWS.put(key,complete);return;
        }
        showView(complete,key);
        if(topologyChanged) {adoptTopology(complete);sky.reset();stormReplies.retire();stormRequestSpan=-1;}
        if(key!=null) VIEWS.put(key,complete);
        if(pocket) REOPEN.follow(complete);
        if(!complete.debug()&&layer.scientific) {layer=MapRaster.Layer.RELIEF;layerButton.setMessage(Component.literal(layerLabel()));}
        if(!pocket) focusGlobeOnce();
    }
    public void receiveStorms(AtmosphereMapPackets.State packet) {
        if(minecraft.level==null||!stormReplies.take(closed,dimension(),sky.latest(),packet))return;
        sky.receive(packet,camera.surface(),System.nanoTime());
    }
    private void adoptTopology(AtlasPackets.View packet) {
        MapProjection.Surface surface=packet.topology()==1?MapProjection.wrapped(packet.side()):MapProjection.bounded(packet.side());
        if(packet.topology()==2) statusLines.add("Six-face display awaits the cube topology's face layout; shown with the bounded wrap.");
        var prior=camera;
        camera=MapAtlasPages.adopt(camera,surface);
        if(pocket&&camera!=prior) {
            camera.setMode(MapCamera.Mode.REGION,false);
            camera.lookAt(prior.centerX(),prior.centerZ(),false);
            camera.zoomTo(prior.targetSpan(),false);
        }
        if(minecraft!=null&&layerButton!=null)
            MapAtlasPages.refreshGlobeControls(prior,camera,cubeFaceLabels,packet.topology(),this::rebuildWidgets);
    }
    public AtlasPackets.View receivedView() {return view;}
    public boolean hasRendered() {return rendered;}
    /** True only after the chart texture has actually been drawn, even when a tick uploads first. */
    public boolean chartRendered() {return !closed&&drawnChart!=null;}
    public boolean isRegional() {return camera.mode()==MapCamera.Mode.REGION;}
    public MapCamera camera() {return camera;}
    public MapRaster.Layer layer() {return layer;}
    public List<Waypoints.Waypoint> waypoints() {return List.copyOf(waypoints);}
    public int textureSize() {return textureSize;}
    /** Puts the view on a place at a given width of ground, immediately; used by runtime tests to frame evidence. */
    public void focus(double x,double z,double span) {cancelGlobeGesture();camera.setMode(MapCamera.Mode.REGION,false);camera.lookAt(x,z,false);camera.zoomTo(span,false);dirty=true;}
    /** Map area in GUI coordinates: x, y, size. */
    public int[] mapBounds() {return new int[]{mapX,mapY,mapSize};}
    public static int cachedViews() {return VIEWS.size();}
    public FrameStats frameStats() {return new FrameStats(frames,firstFrame,maxRaster,maxUpload,lastRaster);}
    private void focusGlobeOnce() {
        if(minecraft.level!=null&&minecraft.player!=null
                &&incoming.focusGlobeOnce(camera,dimension(),minecraft.player.getX(),minecraft.player.getZ()))
            cancelGlobeGesture();
    }
    private void recenter() {
        highlight=null;
        if(minecraft.player!=null) camera.lookAt(minecraft.player.getX(),minecraft.player.getZ(),preferences.animate());
        dirty=true;
    }
    /** Recentres on the player and eases into a 256 m regional view. */
    private void nearYou() {camera.setMode(MapCamera.Mode.REGION,preferences.animate());recenter();camera.zoomTo(256,preferences.animate());}
    private void openPage() {
        // Aim before init requests its first survey, keeping the guide as the return screen.
        if(minerals.centerFind(camera,dimension(),ProspectingSites::entries)) {
            camera.zoomTo(384,false);
            return;
        }
        if(highlight==null) recenterNow();
        else camera.lookAt(highlight.x()+.5,highlight.z()+.5,false);
        camera.zoomTo(384,false);
    }
    private void recenterNow() {if(minecraft.player!=null) camera.lookAt(minecraft.player.getX(),minecraft.player.getZ(),false);dirty=true;}
    private void cycleLayer(int direction) {
        var values=MapRaster.Layer.values();
        do {layer=values[Math.floorMod(layer.ordinal()+direction,values.length)];}
        while(layer.scientific&&(view==null||!view.debug()));
        layerButton.setMessage(Component.literal(layerLabel()));dirty=true;
    }
    private void cycleLayer() {cycleLayer(1);}
    private String dimension() {return minecraft.level==null?"minecraft:overworld":minecraft.level.dimension().identifier().toString();}
    private void addCenterWaypoint() {
        var point=MapInteraction.center(drawnCamera,camera);
        addWaypoint(point.x(),point.z());
    }
    private void addWaypoint(double x,double z) {
        if(!waypointFile.writable()||waypoints.size()>=Waypoints.MAX) return;
        int[] colours={0xfff08bd8,0xff56b4e9,0xfff0e442,0xff009e73,0xffe69f00,0xffcc79a7};
        waypoints.add(new Waypoints.Waypoint("Waypoint "+(waypoints.size()+1),dimension(),(int)Math.floor(x),(int)Math.floor(z),colours[waypoints.size()%colours.length]));
        if(waypointFile.save()) invalidateRaster();
    }
    private void removeWaypointNear(double screenX,double screenY) {
        // A repeated Delete must not erase the next pin under a stale banner.
        if(!waypointFile.writable()||!preferences.showWaypoints||drawnCamera==null||drawnRevision!=revision) return;
        double scale=textureSize/(double)mapSize;
        int index=pocket?atlasPinAt(drawnCamera,screenX,screenY)
                :WrappedMap.paintedAt(waypoints,dimension(),drawnBitmap,drawnCamera,textureSize,
                (screenX-mapX)*scale,(screenY-mapY)*scale,drawnChart);
        if(index>=0) {waypoints.remove(index);if(waypointFile.save()) invalidateRaster();}
    }
    private static final MapAtlasPages.RequestGate SURVEY_GATE=new MapAtlasPages.RequestGate();
    private void requestSurvey(long now) {
        if(!ClientPlayNetworking.canSend(AtlasPackets.Request.TYPE)) return;
        var window=MapSurveyWindow.forCamera(camera);
        if(requestedKey!=null && requestMode==AtlasPackets.VIEW)
            window=window.retain(camera,requestedWindow);
        int level=window.level(),cx=window.x(),cz=window.z(),side=camera.side();
        boolean wrapped=camera.surface().latitudeLongitude()&&camera.surface().wrapsX()&&camera.surface().wrapsZ();
        String key=window.key(pocket,dimension(),side,wrapped);
        if(!key.equals(candidateKey)) {candidateKey=key;candidateSince=now;}
        boolean settled=now-candidateSince>=MapFramePolicy.SETTLE_NS;
        if(!key.equals(shownKey)&&(settled||window.expanding(camera,view))) {
            var cached=VIEWS.get(key);
            if(window.matches(cached,view)) {
                var preview=MapAtlasPages.withHeader(cached,view);
                if(preview!=null) showView(preview,key);
            }
        }
        boolean changed=!key.equals(requestedKey)||requestMode!=AtlasPackets.VIEW;
        if(SURVEY_GATE.ready(now,changed)
                &&(requestMode!=AtlasPackets.VIEW||requestedKey==null||!changed||settled)) {
            // A slow fully revealed view may take longer than the retry interval. Retries keep the same token so they
            // cannot invalidate the work already producing this exact view; moving or changing mode still gets a new one.
            // A tracking heartbeat may reuse the authorized terrain. An unanswered
            // check still retries as a plain request, including on an unchanged key.
            boolean tracking=!changed&&pocket&&view!=null&&!view.others().isEmpty()
                    &&key.equals(shownKey)&&!pendingKeys.containsKey(token);
            if(changed) {pendingKeys.clear();pendingKeys.put(++token,key);}
            else pendingKeys.putIfAbsent(token,key);
            var request=new AtlasPackets.Request(token,cx,cz,level,true,requestMode);
            if(changed||tracking) checking=pocket&&(view==null||tracking)&&requestMode==AtlasPackets.VIEW
                    &&ClientPlayNetworking.canSend(AtlasPackets.Check.TYPE)?REOPEN.offer(request,VIEWS.get(key)):null;
            ClientPlayNetworking.send((changed||tracking)&&checking!=null?checking:request);
            SURVEY_GATE.sent(now);
            requestMode=AtlasPackets.VIEW;requestedKey=key;requestedWindow=window;
        }
    }
    @Override public void tick() {
        long now=System.nanoTime();
        if(closed) return;
        if(!minecraft.isWindowActive()) cancelGlobeGesture();
        if(!editingLabel()&&MapGamepads.SHARED.ready(preferences)) pollGamepad();
        if(closed) return; // Controller actions can replace this screen inside pollGamepad.
        // A second level may have the same topology but a much earlier weather clock.
        if(stormReplies.enter(minecraft.level==null?null:dimension())) {sky.reset();stormRequestSpan=-1;}
        if(!pocket&&preferences.atmosphere&&view!=null&&ClientPlayNetworking.canSend(AtmosphereMapPackets.Request.TYPE)) {
            boolean whole=camera.mode()==MapCamera.Mode.GLOBE;
            var frame=PlanetMapCloudOverlayPolicy.frame(whole,view==null?0:view.topology(),camera.side(),
                    camera.centerX(),camera.centerZ(),camera.span());
            int span=frame.span(),cx=frame.centerX(),cz=frame.centerZ();
            long gameTick=minecraft.level==null?Long.MIN_VALUE:minecraft.level.getGameTime();
            boolean changed=cx!=stormRequestX||cz!=stormRequestZ||span!=stormRequestSpan;
            var connection=minecraft.getConnection();
            if(STORM_REQUESTS.due(connection,gameTick,changed,stormReplies.pending())) {
                ClientPlayNetworking.send(new AtmosphereMapPackets.Request(stormReplies.next(),cx,cz,span));
                STORM_REQUESTS.sent(connection,gameTick,changed);
                stormRequestX=cx;stormRequestZ=cz;stormRequestSpan=span;
            }
        }
        requestSurvey(now);
        if(!pocket&&minecraft.level!=null&&camera.mode()==MapCamera.Mode.GLOBE&&layer==MapRaster.Layer.RELIEF) {
            String dimension=dimension();
            boolean planet=view!=null&&view.topology()!=2&&dimension.equals(view.dimension());
            var request=charts.request(dimension,now,planet,()->ClientPlayNetworking.canSend(GlobeChartPackets.Request.TYPE));
            if(request!=null) ClientPlayNetworking.send(request);
        }
        if(pocket) {
            var level=shoreWorld();
            shorelines.tick(level,rasterCamera(),view==null?List.of():view.points(),
                    (x,z)->AtlasInk.shoreWater(level,x,z));
            if(preferences.showPlayer&&minecraft.player!=null&&rendered&&frame==null) {
                double x=minecraft.player.getX(),z=minecraft.player.getZ();
                double delta=Math.max(Math.abs(x-inkX),Math.abs(z-inkZ));
                if(delta*mapSize>=3*camera.span()) {
                    if(shorelines.travelRefresh(mapSize,uploaded.camera(),printedPlayer,x,z)) invalidateRaster();
                    else {inkX=x;inkZ=z;} // Keep the three-pixel movement threshold on return.
                }
            }
        }
        if(globeButton!=null) globeButton.active=camera.targetMode()!=MapCamera.Mode.GLOBE;
        if(mapButton!=null) mapButton.active=camera.targetMode()!=MapCamera.Mode.REGION;
        if(glowButton!=null&&glowButton.isVisible()==region()) layoutSkyControls();
        scheduleFrame(now);
    }
    /** SDL's gamepad buttons in the order of GLFW's standard layout, which {@link #applyGamepad} and the camera read: A, B, X,
     *  Y, left and right bumpers, back, start, guide, the two stick clicks, then the d-pad up, right, down, left. */
    private static final int[] GAMEPAD_BUTTONS={SDLGamepad.SDL_GAMEPAD_BUTTON_SOUTH,SDLGamepad.SDL_GAMEPAD_BUTTON_EAST,
            SDLGamepad.SDL_GAMEPAD_BUTTON_WEST,SDLGamepad.SDL_GAMEPAD_BUTTON_NORTH,SDLGamepad.SDL_GAMEPAD_BUTTON_LEFT_SHOULDER,
            SDLGamepad.SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER,SDLGamepad.SDL_GAMEPAD_BUTTON_BACK,SDLGamepad.SDL_GAMEPAD_BUTTON_START,
            SDLGamepad.SDL_GAMEPAD_BUTTON_GUIDE,SDLGamepad.SDL_GAMEPAD_BUTTON_LEFT_STICK,SDLGamepad.SDL_GAMEPAD_BUTTON_RIGHT_STICK,
            SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_UP,SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_RIGHT,SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_DOWN,
            SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_LEFT};
    private long gamepad;
    /** Only the open map reads input and owns the handle. SDL discovery can still pick up a newly connected pad. */
    private void pollGamepad() {
        if(gamepad!=0&&!SDLGamepad.SDL_GamepadConnected(gamepad)) {SDLGamepad.SDL_CloseGamepad(gamepad);gamepad=0;}
        if(gamepad==0) {
            if(!SDLGamepad.SDL_HasGamepad()) return;
            var ids=SDLGamepad.SDL_GetGamepads();
            if(ids==null) return;
            try {
                if(ids.remaining()>0) gamepad=SDLGamepad.SDL_OpenGamepad(ids.get(ids.position()));
            } finally {
                SDLStdinc.SDL_free(ids);
            }
            if(gamepad==0) return;
        }
        float[] axes=new float[6];byte[] buttons=new byte[15];
        for(int i=0;i<4;i++) axes[i]=Math.max(-1,SDLGamepad.SDL_GetGamepadAxis(gamepad,SDLGamepad.SDL_GAMEPAD_AXIS_LEFTX+i)/32767F);
        axes[4]=SDLGamepad.SDL_GetGamepadAxis(gamepad,SDLGamepad.SDL_GAMEPAD_AXIS_LEFT_TRIGGER)/32767F*2-1;
        axes[5]=SDLGamepad.SDL_GetGamepadAxis(gamepad,SDLGamepad.SDL_GAMEPAD_AXIS_RIGHT_TRIGGER)/32767F*2-1;
        for(int i=0;i<15;i++) buttons[i]=(byte)(SDLGamepad.SDL_GetGamepadButton(gamepad,GAMEPAD_BUTTONS[i])?1:0);
        applyGamepad(axes,buttons,.05);
    }
    /** Controller input as GLFW's standard gamepad layout reports it; public so a runtime test can drive the same path. */
    public void applyGamepad(float[] axes,byte[] buttons,double seconds) {
        var before=rasterCamera();
        var actions=MapInteraction.gamepad(camera,axes,buttons,previousButtons,seconds,preferences.sensitivity);
        if(!actions.isEmpty()||((spin.spinning()||spin.held())&&!before.equals(rasterCamera()))) cancelGlobeGesture();
        for(var action:actions) {
            if(pocket&&action!=MapCamera.Action.ADD_WAYPOINT&&action!=MapCamera.Action.RECENTER&&action!=MapCamera.Action.CLOSE) continue;
            switch(action) {
                case RECENTER -> recenter();
                case CLOSE -> onClose();
                case NEXT_LAYER -> cycleLayer(1);
                case TOGGLE_VIEW -> camera.toggleView(preferences.animate());
                case PREVIOUS_FACE -> camera.selectFace(Math.floorMod(camera.viewFace()-1,6),preferences.animate());
                case NEXT_FACE -> camera.selectFace((camera.viewFace()+1)%6,preferences.animate());
                case SETTINGS -> openSettings();
                case ADD_WAYPOINT -> addCenterWaypoint();
            }
        }
        previousButtons=buttons.clone();
        if(!before.equals(rasterCamera())) lastStickMotion=System.nanoTime();
    }
    private ClientLevel shoreWorld() {
        return view!=null&&view.dimension().equals(dimension())?minecraft.level:null;
    }
    private MapRaster.Camera rasterCamera() {
        int sea=view==null?63:view.seaLevel(),level=view==null?0:view.level();
        var style=pocket||camera.mode()==MapCamera.Mode.REGION?preferences.style:GlobeDesk.skyStyle(preferences.style);
        return MapRaster.Camera.of(camera,sea,layer,style,level);
    }
    private MapRaster.Scene scene(AtlasPackets.View snapshot) {
        var markers=new ArrayList<MapRaster.Marker>();var style=preferences.style;
        if(snapshot!=null) {
            if(preferences.showSpawn&&snapshot.spawnKnown()) markers.add(new MapRaster.Marker(snapshot.spawnX(),snapshot.spawnZ(),style.spawn(),MapRaster.Marker.Shape.SPAWN,0));
            if(preferences.showOthers&&snapshot.dimension().equals(dimension())) for(var other:snapshot.others()) markers.add(new MapRaster.Marker(other.x(),other.z(),style.others(),MapRaster.Marker.Shape.OTHER,0));
        }
        if(preferences.showWaypoints) for(var w:waypoints) if(w.dimension().equals(dimension())) markers.add(new MapRaster.Marker(w.x(),w.z(),w.color(),MapRaster.Marker.Shape.WAYPOINT,0));
        return new MapRaster.Scene(snapshot==null?List.of():snapshot.points(),markers);
    }
    private GlobeChart chartFor(MapRaster.Camera cam) {
        if(pocket||minecraft.level==null) return null;
        var data=charts.get(dimension());
        return MapRaster.chartCompatible(cam,data)
                &&(view==null||view.dimension().equals(dimension())&&view.topology()!=2)?data:null;
    }
    private void scheduleFrame(long now) {
        // The binding and loading text draw immediately. Keep the worker
        // free for the first complete, authorized page instead of a blank one.
        if(closed||texture==null||pocket&&view==null||worker.isShutdown()||frame!=null&&!frame.isDone()) return;
        var cam=rasterCamera();
        // Let the first survey finish. Change the source revision once, retaining
        // the visible texture until the worker has prepared the new relief.
        var reliefChart=chartFor(cam);
        if(frame==null&&reliefChart!=chart) {chart=reliefChart;invalidateRaster();}
        // Let an in-flight page finish before advancing the revision, even on a slow worker.
        if(pocket&&frame==null&&shorelines.takeRefresh()) invalidateRaster();
        if(!dirty&&frame==null&&uploaded!=null&&uploaded.atlas()==terrain&&uploaded.revision()==revision
                &&uploaded.camera().equals(cam)) return;
        var wanted=new MapFramePolicy.Source(terrain,cam,revision);
        long interval=MapFramePolicy.interval(cam);
        boolean moving=camera.moving()||dragging||spin.spinning()||lastStickMotion!=0&&now-lastStickMotion<75_000_000L;
        boolean inMotion=moving||instantMotion.active(cam,now);
        boolean rotating=rotationPace.active(wanted,uploaded,inMotion,now);
        // Tiny wheel steps may settle in one update even with easing on.
        // Keep intermediate progress without accelerating the raster cadence.
        boolean snapped=!inMotion&&snappedMotion.active(cam,now);
        if(frame!=null) {
            try {
                var finished=frame.join(); // isDone above, never wait for the worker
                lastRaster=finished.elapsed();maxRaster=Math.max(maxRaster,lastRaster);
                // A packet can arrive after painting. Never delay an exact pose.
                // The upload rechecks alignment and expiry after the terrain transfer.
                boolean holdPair=!pocket&&preferences.atmosphere&&((rotating&&now-lastUpload<2*interval)
                        ||(snapped&&!cam.regional()&&now-lastUpload<interval+lastRaster))
                        &&!finished.source().matches(wanted)&&sky.holdForReplacement(finished.atmosphere(),shownCamera,cam,now);
                if(holdPair&&now-lastFrame<rotationPace.period()) return;
                // On a slow worker, dropping the last drag frame can leave the screen
                // frozen for two rasters. Never park a result for this extra preview.
                boolean release=!inMotion&&!snapped&&now-lastFrame>=interval&&now-lastUpload>=interval
                        &&uploaded!=null&&pendingPreview.reachesRelease(finished.source().camera(),cam,uploaded.camera());
                if(!holdPair&&finished.size()==textureSize&&finished.source().usable(wanted,uploaded,inMotion||snapped||release)) {
                    if(rendered&&now-lastUpload<(rotating?rotationPace.uploadGap():interval)) return;
                    long start=System.nanoTime();
                    uploadPixels(finished.pixels());
                    uploadSky(finished.atmosphere(),finished.source().camera());
                    long upload=System.nanoTime()-start;
                    maxUpload=Math.max(maxUpload,upload);
                    if(!cam.regional()) rotationPace.record(lastRaster,upload);
                    if(!rendered) firstFrame=System.nanoTime()-opened;
                    uploadedChart=finished.chart();
                    if(pocket) {
                        // A retired raster never changed the reservation on the displayed page.
                        printedPlayer=finished.player();
                        shorelines.uploaded();
                        if(ClientPlayNetworking.canSend(AtlasPackets.Check.TYPE)) REOPEN.prepare(view,VIEWS.get(shownKey),worker);
                    }
                    uploaded=finished.source();shownCamera=pendingPreview.handoff(uploaded.camera(),cam);
                    lastUpload=now;rendered=true;frames++;
                }
                // The native upload copied the pixels, or the result was discarded.
                // A parked frame returned above still owns its array.
                sparePixels=finished.pixels();
            } catch(CompletionException|CancellationException e) {
                RealisticWorldgen.LOGGER.error("Cannot prepare planet map",e);
                retryAfter=now+500_000_000L;
            }
            frame=null;
            // Never submit a second job with the old source after a layer switch or reply.
            if(chart!=reliefChart) return;
        }
        // The exact final pose matters even on the update that made moving() false.
        // Duplicate dirty events (including a drag that returns to its start) do no work.
        if(wanted.matches(uploaded)) {dirty=false;return;}
        if(rotating) interval=rotationPace.delay();
        if(lastFrame!=0&&now-lastFrame<interval||retryAfter!=0&&now-retryAfter<0) return;
        if(!dragging&&zoomFinish.defer(camera,wanted,uploaded,lastRaster,now)) return;
        dirty=false;retryAfter=0;
        var scene=scene(view);int size=textureSize;
        MapRaster.Marker player;
        if(pocket&&preferences.showPlayer&&minecraft.player!=null) {
            inkX=minecraft.player.getX();inkZ=minecraft.player.getZ();
            player=new MapRaster.Marker(inkX,inkZ,0,MapRaster.Marker.Shape.PLAYER,0);
            scene.markers().add(player);
        } else player=null;
        var shores=pocket?shorelines.snapshot(shoreWorld(),cam,scene.points()):Map.<Long,AtlasShores.Mask>of();
        // Capture GUI-owned state now. The packet may change during the terrain pass.
        // A first regional frame replaces a globe-specific sheet. Project
        // them together before committing either to avoid a bare terrain flash.
        var prior=shownCamera;
        boolean glow=!pocket&&!cam.regional()&&preferences.glow;
        String skyDimension=!pocket&&preferences.atmosphere&&(!cam.regional()||now>=skyRetry)?dimension():null;
        var displayed=skyDimension==null?null:sky.displayedAt(cam);
        pendingPreview.begin(cam);
        int[] transfer=sparePixels;
        sparePixels=null;
        // A retired raster can finish after a dialog returns us to a new worker.
        // Its press owns mutable scratch arrays, so keep it with that job.
        var pageInk=ink;
        var ground=pocket&&!rendered?REOPEN.ground(view,cam,size):null;
        frame=CompletableFuture.supplyAsync(()->{
            long start=System.nanoTime();
            var pixels=pocket?pageInk.render(size,cam,scene,transfer,shores,ground)
                    :WrappedMap.render(size,cam,scene,transfer,reliefChart);
            if(glow) GlobeHalo.paint(pixels,size,cam);
            MapFramePolicy.nativePixels(pixels);
            PlanetAtmosphereLayer.Frame weather=null;
            var sample=skyDimension==null?null:sky.terrainReading(cam,prior,skyDimension,displayed,System.nanoTime());
            if(sample!=null) {
                try {weather=sky.prepare(cam,sample.data(),sample.received());}
                catch(RuntimeException e) {RealisticWorldgen.LOGGER.error("Cannot project atmosphere",e);}
            }
            return new RenderedFrame(pixels,size,wanted,System.nanoTime()-start,weather,reliefChart,player);
        },worker);
        rotationPace.submitted(rotating,now-lastFrame);
        lastFrame=now;
    }

    // The frame-start timestamp can already be stale after a queue wait, raster or terrain upload.
    private void uploadSky(PlanetAtmosphereLayer.Frame result,MapRaster.Camera target) {
        if(result!=null&&preferences.atmosphere&&sky.uploadable(result,target,shownCamera,System.nanoTime()))
            sky.upload(minecraft.getTextureManager(),result);
    }

    private void uploadPixels(int[] pixels) {
        texture.getPixels().getPixelBytes().order(java.nio.ByteOrder.nativeOrder()).asIntBuffer().put(pixels);
        texture.upload();
    }

    private void drawTerrain(GuiGraphicsExtractor g) {
        // A late chart can change the hit beneath a stationary pointer.
        if(drawnChart!=uploadedChart) pickedCamera=null;
        drawnChart=uploadedChart;
        var bitmap=uploaded.camera();
        drawnBitmap=bitmap;
        var goal=rasterCamera();
        if(frame!=null) pendingPreview.observe(goal);
        if(bitmap.equals(goal)||pocket&&bitmap.span()!=goal.span()) {
            shownCamera=bitmap;
            g.blit(GuiPipeline.TEXTURED,TEXTURE,mapX,mapY,0,0,mapSize,mapSize,textureSize,textureSize,textureSize,textureSize);
            return;
        }
        var preview=MapFramePolicy.preview(bitmap,goal);
        if(preview!=null) shownCamera=goal;
        else preview=MapFramePolicy.preview(bitmap,shownCamera);
        // Both hit testing and overlays use shownCamera. Keep the last visible pose on a large jump.
        g.enableScissor(mapX,mapY,mapX+mapSize,mapY+mapSize);
        var pose=g.pose();pose.pushMatrix();
        pose.translate(mapX,mapY);
        if(preview!=null) {
            float dx=(float)(preview.x()*mapSize),dy=(float)(preview.y()*mapSize);
            if(pocket) {dx=Math.round(dx);dy=Math.round(dy);}
            pose.translate(dx,dy);
            pose.scale((float)preview.scale(),(float)preview.scale());
        }
        g.blit(GuiPipeline.TEXTURED,TEXTURE,0,0,0,0,mapSize,mapSize,textureSize,textureSize,textureSize,textureSize);
        pose.popMatrix();g.disableScissor();
    }
    /** Renders and uploads one worst-case frame for a planet of the given side, synchronously, returning raster and upload nanoseconds. For runtime budget checks. */
    public long[] benchmarkFrame(int side,int topology,List<AtlasStore.Cell> points) {
        var surface=topology==1?MapProjection.wrapped(side):MapProjection.bounded(side);
        var probe=new MapCamera(surface);
        long[] result=new long[4];
        for(var mode:new MapCamera.Mode[]{MapCamera.Mode.GLOBE,MapCamera.Mode.REGION}) {
            probe.setMode(mode,false);
            if(mode==MapCamera.Mode.REGION) {probe.setMode(mode,false);probe.zoom(40,1,false);}
            var cam=MapRaster.Camera.of(probe,63,MapRaster.Layer.RELIEF,preferences.style,MapCamera.levelFor(probe.requestSpan()));
            long start=System.nanoTime();int[] pixels=MapFramePolicy.nativePixels(MapRaster.render(textureSize,cam,new MapRaster.Scene(points,List.of())));
            long raster=System.nanoTime()-start;start=System.nanoTime();
            uploadPixels(pixels);long upload=System.nanoTime()-start;
            int i=mode==MapCamera.Mode.GLOBE?0:2;result[i]=raster;result[i+1]=upload;
        }
        invalidateAccess();return result;
    }
    @Override public void extractBackground(GuiGraphicsExtractor g) {g.fill(0,0,width,height,pocket?0xaa170e0b:preferences.style.background());}
    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        long now=System.nanoTime();
        boolean animate=preferences.animate();
        spin.advance(camera,now,animate);
        camera.update((now-lastUpdate)/1e9,animate);lastUpdate=now;
        if(snappedMotion.settled(camera)) snappedMotion.note(rasterCamera(),now);
        int mouseX=g.mouseX(),mouseY=g.mouseY();
        cursorX=mouseX;cursorY=mouseY;
        scheduleFrame(now);
        if(pocket) {
            drawBook(g,mouseX,mouseY);
            return;
        }
        GlobeDesk.background(g,width,height,preferences.style);
        GlobeDesk.desk(g,font,width,height,camera.mode()==MapCamera.Mode.REGION);
        if(rendered) {drawTerrain(g);drawnCamera=shownCamera;drawnRevision=uploaded.revision();}
        updateSky(now);
        overlays(g,mouseX,mouseY);
        drawPanel(g);
        super.extractRenderState(g);
        var notice=waypointFile.notice();
        if(notice!=null) {
            int x=mapX+4,y=mapY+4;
            int w=Math.max(font.width(notice.title),font.width(notice.detail));
            g.fill(x-2,y-2,x+w+2,y+20,0xf0181c25);
            g.text(font,notice.title,x,y,0xffffcb75,false);
            g.text(font,notice.detail,x,y+10,0xfff5f7fa,false);
        }
    }
    private void drawBook(GuiGraphicsExtractor g,int mx,int my) {
        paws.clear();
        hovered=null;
        if(highlight!=null) highlight=AtlasWildlife.retain(highlight,dimension(),WildlifeMap.sightings());
        lettering.clear();
        book.binding(g);
        if(rendered) {
            drawTerrain(g);drawnCamera=shownCamera;drawnRevision=uploaded.revision();
            overlays(g,mx,my);
        }
        var cam=drawnCamera==null?rasterCamera():drawnCamera;
        if(!rendered&&minerals.hasCharts()) {
            g.enableScissor(mapX,mapY,mapX+mapSize,mapY+mapSize);
            minerals.pending(g,font,cam,book,dimension());
            g.disableScissor();
        }
        var target=inside(mx,my)?worldAt(mx,my):new double[]{cam.centerX(),cam.centerZ()};
        var s=target==null?null:sampleAt(target[0],target[1]);
        String name=s==null?Component.translatable("gui.realistic_worldgen.atlas."+
                (view==null?"loading":target==null?"edge":"blank")).getString():biomeName(s.biome());
        String coords=target==null?"":(int)Math.floor(target[0])+"  /  "+(int)Math.floor(target[1]);
        if(s!=null&&s.has(AtlasSample.WATERFALL))
            name=Component.translatable("gui.realistic_worldgen.atlas.falls").getString();
        int hit=inside(mx,my)&&preferences.showWaypoints?atlasPinAt(cam,mx,my):-1;
        if(hit>=0) {
            var pin=waypoints.get(hit);
            name=pin.name();
            coords=pin.x()+"  /  "+pin.z();
        }
        var selected=hit>=0?null:hovered!=null?hovered:highlight;
        if(selected!=null) {
            name=animalName(selected);
            coords=selected.x()+"  /  "+selected.z();
        }
        var mineral=hit<0?minerals.hover:null;
        if(hit<0&&mineral==null&&selected==null&&place==null)mineral=minerals.selectedChart(cam,dimension());
        if(mineral!=null) {
            name=minerals.displayName(mineral);
            coords=mineral.x()+"  /  "+mineral.z();
        }
        book.notes(g,font,title.getString(),name,coords,cam,selected!=null&&mineral==null,minerals.mode,preferences.atlasLabels,keyPage);
        lettering.editor(g,font);
        var notice=waypointFile.notice();
        if(notice!=null) g.text(font,notice.title,mapX+4,mapY+4,0xff8b261b,false);
    }

    private static final Identifier WAYFINDERS=Identifier.fromNamespaceAndPath(
            "realistic_worldgen","textures/gui/atlas_wayfinders.png");

    private int atlasPinAt(MapRaster.Camera cam,double x,double y) {
        if(waypoints.isEmpty()) return -1;
        var sheets=AtlasInk.LIBRARY.get(minecraft.getResourceManager());
        var cover=paws.cover(sheets.paw(),minerals.cover(sheets.oreSeals()));
        return book.pinAt(waypoints,dimension(),cam,x,y,sheets.wayfinders(),cover);
    }

    private void atlasPins(GuiGraphicsExtractor g,MapRaster.Camera cam) {
        for(var m:scene(view).markers()) {
            double[] p=WrappedMap.screen(mapSize,cam,m.x(),m.z());
            if(p[3]<=0) continue;
            int x=mapX+(int)p[0],y=mapY+(int)p[1];
            if(book.underCompass(x,y)) continue;
            boolean flag=m.shape()==MapRaster.Marker.Shape.WAYPOINT;
            int cell=flag?2:m.shape()==MapRaster.Marker.Shape.SPAWN?3:1;
            int left=book.markerLeft(x,flag),top=book.markerTop(y,flag);
            g.blit(GuiPipeline.TEXTURED,WAYFINDERS,left,top,cell*16,0,16,16,64,16);
        }
    }

    private String animalName(WildlifeMap.Sighting mark) {
        String key="entity.realistic_worldgen."+mark.species();
        String label=Component.translatable(key).getString();
        if(label.equals(key)) label=PlaceDescription.pretty(mark.species());
        return mark.form().equals("shiny")?Component.translatable("gui.realistic_worldgen.atlas.shiny",label).getString():label;
    }

    // Re-index only when a complete surveyed page replaces the visible one.
    private void placeNames(List<MapLabels.Request> requests,MapRaster.Camera cam) {
        if((pocket?!preferences.atlasLabels:!preferences.labels)||uploaded==null||!(uploaded.atlas() instanceof AtlasPackets.View ground)) return;
        var places=placeIndex.ready(ground.points(),ground.seaLevel(),worker);
        if(places.isEmpty()) return;
        int limit=drawnChart!=null?Math.clamp(mapSize/155,1,3):Math.clamp(mapSize/58,2,9);
        int first=requests.size();
        var used=new HashSet<String>();
        for(var place:places) {
            if (!pocket && !cam.regional() && place.type().equals("falls")) continue;
            var p=WrappedMap.screen(mapSize,cam,place.x(),place.z(),drawnChart);
            if(p[3]<=0) continue;
            String name=lettering.label(place);
            if(used.contains(name)) continue;
            int u=mapX+(int)p[0],v=mapY+(int)p[1];
            if(pocket&&book.underCompass(u,v)) continue;
            boolean near=false;
            for(int j=first;j<requests.size();j++) {
                var prior=requests.get(j);
                if(Math.abs(prior.x()-u)<88&&Math.abs(prior.y()-v)<43) {near=true;break;}
            }
            if(near) continue;
            used.add(name);
            if(pocket) lettering.register(name,place);
            int tone=pocket?(place.water()?AtlasLettering.WATER:AtlasLettering.LAND):0xfff0d9a9;
            requests.add(new MapLabels.Request(u,v,name,tone,place.rank(),place.type().equals("falls")?10:3));
            if(requests.size()-first>=limit) break;
        }
    }

    private void paw(GuiGraphicsExtractor g,MapRaster.Camera cam,WildlifeMap.Sighting sight,
                     List<MapLabels.Request> text,boolean selected,double[] player) {
        if(!sight.dimension().equals(dimension())) return;
        var p=WrappedMap.screen(mapSize,cam,sight.x()+.5,sight.z()+.5);
        if(p[3]<=0) return;
        int x=mapX+(int)p[0],y=mapY+(int)p[1];
        if(book.underCompass(x,y)) return;
        // Reserve the selected footprint even before selection to keep the hit target fixed.
        var moved=book.clearHeading(x,y,11,p,player,textureSize);
        if(moved!=null) {
            if(x==moved.x()&&Math.abs(moved.y()-y)>=17) {
                int top=moved.y()>y?moved.y()-11:moved.y()+8;
                g.fill(x,top,x+1,top+3,0xff7a4424);
            } else if(y==moved.y()&&Math.abs(moved.x()-x)>=17) {
                int left=moved.x()>x?moved.x()-11:moved.x()+8;
                g.fill(left,y,left+3,y+1,0xff7a4424);
            }
            x=moved.x();y=moved.y();
        }
        if(Math.abs(cursorX-x)<9&&Math.abs(cursorY-y)<9) hovered=sight;
        if(selected) {
            g.fill(x-10,y-10,x+10,y+10,0xffffdea2);
            g.outline(x-11,y-11,22,22,0xff9f3320);
        }
        if(!waypoints.isEmpty()) paws.stamp(x,y,selected);
        g.blit(GuiPipeline.TEXTURED,PAW,x-8,y-8,0,0,16,16,16,16);
        boolean named=selected||hovered==sight;
        text.add(new MapLabels.Request(x,y,named?animalName(sight):"",0xff8f2814,named?120:0,10));
    }

    private void atlasLettering(GuiGraphicsExtractor g,MapRaster.Camera cam,double[] player) {
        var text=new ArrayList<MapLabels.Request>();
        text.add(new MapLabels.Request(book.compassX(),book.compassY(),"",0,0,book.radius()));
        if(player!=null&&player[3]>0) text.add(new MapLabels.Request(mapX+player[0]*mapSize/textureSize,
                mapY+player[1]*mapSize/textureSize,"",0,0,10));
        double scale=mapSize/(double)textureSize;
        if(view!=null) {
            if(preferences.showSpawn&&view.spawnKnown())
                request(text,cam,scale,view.spawnX(),view.spawnZ(),"",0,0,9);
            if(preferences.showOthers&&view.dimension().equals(dimension())) for(var other:view.others())
                request(text,cam,scale,other.x(),other.z(),preferences.atlasLabels?other.name():"",AtlasLettering.WATER,65,9);
        }
        if(preferences.showWaypoints) for(var w:waypoints) if(w.dimension().equals(dimension()))
            request(text,cam,scale,w.x(),w.z(),preferences.atlasLabels?w.name():"",AtlasLettering.PIN,55,13);
        minerals.draw(g,font,cam,book,dimension(),text,player,textureSize);
        for(var sight:WildlifeMap.sightings()) if(!sight.equals(highlight)) paw(g,cam,sight,text,false,player);
        if(highlight!=null) paw(g,cam,highlight,text,true,player);
        placeNames(text,cam);
        lettering.render(g,font,book,text,minecraft.options.forceUnicodeFont().get(),
                minecraft.options.japaneseGlyphVariants().get());
    }

    private void toggleAtlasLabels() {
        preferences.atlasLabels=!preferences.atlasLabels;
        preferences.save();
        lettering.clear();
    }

    private boolean editingLabel() {return pocket&&lettering!=null&&lettering.input!=null;}

    @Override public boolean charTyped(CharacterEvent event) {
        return editingLabel()?lettering.input.charTyped(event):super.charTyped(event);
    }

    private int info(GuiGraphicsExtractor g,String text,int y,int color) {
        float s=(float)preferences.uiScale;
        int step=(int)Math.ceil(11*s);
        if(y+step<=height-34) label(g,font.plainSubstrByWidth(text,(int)(136/s)),width-151,y,color);
        return y+step;
    }

    private void drawPanel(GuiGraphicsExtractor g) {
        int sx=width-153,y=155;
        int white=0xffe4f0f5,mint=0xff97e2d7,muted=0xff9eb9c6;
        if(preferences.atmosphere) {
            if(stormHover!=null) {
                y=stormRows(g,stormHover,sx+2,y,mint);
                if(system!=null) y=legendText(g,system,sx+2,y,136,white,true);
            } else {
                String status=system!=null?system:conditions!=null?conditions:visibleSky!=null?"Hover to inspect sky":
                        ClientPlayNetworking.canSend(AtmosphereMapPackets.Request.TYPE)?"Sampling atmosphere...":"Weather unavailable";
                y=legendText(g,status,sx+2,y,136,mint,true);
            }
            if(!localWind.isEmpty()) y=info(g,localWind,y,white);
            if(preferences.legend&&y+23<height-29) {
                y=Math.max(swatch(g,sx+2,y,58,0xffecf6ff,"Cloud"),swatch(g,sx+72,y,58,0xff0d98f0,"Rain"));
                y=Math.max(swatch(g,sx+2,y,58,0xff5ab7f4,"Mixed"),swatch(g,sx+72,y,58,0xffa7d7f7,"Snow"))+4;
                if(y+12<height-34) {
                    y=Math.max(swatch(g,sx+2,y,58,0xff25e3e9,"Light rain"),swatch(g,sx+72,y,58,0xff362088,"Heavy rain"))+1;
                }
                y=legendText(g,"H high / L low pressure",sx+2,y,136,muted,true);
                y=legendText(g,"Arrows show motion",sx+2,y,136,muted,true);
            }
            y+=4;
        }
        if(view==null) {
            info(g,ClientPlayNetworking.canSend(AtlasPackets.Request.TYPE)?"Awaiting survey...":"Atlas unavailable",y,muted);
            return;
        }
        if(y<height-41) g.fill(sx,y-3,sx+140,y-2,0xff35505e);
        y=info(g,view.shared()?"Shared exploration":"Private exploration",y,mint);
        double percent=view.explored()*25600.0/view.side()/view.side();
        y=info(g,String.format(Locale.ROOT,"%.4f%% explored",percent),y,white);
        if(minecraft.player!=null) y=info(g,"You   "+minecraft.player.getBlockX()+"  "+minecraft.player.getBlockZ(),y,white);
        if(view.spawnKnown()) y=info(g,"Spawn   "+view.spawnX()+"  "+view.spawnZ(),y,0xffffd580);
        for(var line:statusLines) y=info(g,line,y,0xffffb692);
        if(preferences.legend&&height-y>55) {
            y+=3;
            for(var entry:MapRaster.legend(layer,preferences.style,drawnChart!=null&&!region())) {
                if(y>height-43) break;
                y=swatch(g,sx+2,y,126,entry.color(),entry.label());
            }
        }
    }
    // Keep units with their values, even at a large UI scale on a short screen.
    private int stormRows(GuiGraphicsExtractor g,PlanetWeatherGlyphs.Readout hover,int x,int y,int mint) {
        int room=(height-34-y)/3;
        if(room<6) return height;
        int width=Math.max(font.width(hover.title()),Math.max(font.width(hover.intensity()),font.width(hover.motion())));
        float scale=Math.min((float)preferences.uiScale,Math.min(136f/width,room/11f));
        var pose=g.pose();
        pose.pushMatrix();pose.translate(x,y);pose.scale(scale,scale);
        g.text(font,hover.title(),0,0,mint,true);
        g.text(font,hover.intensity(),0,11,0xffffd580,true);
        g.text(font,hover.motion(),0,22,0xffbce7ff,true);
        pose.popMatrix();
        return y+(int)Math.ceil(33*scale);
    }

    private int swatch(GuiGraphicsExtractor g,int x,int y,int room,int color,String name) {
        if(y+11<=height-34) g.fill(x,y+2,x+7,y+7,color);
        return legendText(g,name,x+10,y,room,0xffc9dce5,false);
    }

    private void drawScale(GuiGraphicsExtractor g,MapRaster.Camera cam) {
        var bar=PlanetMapScale.at(cam,mapSize);
        if(bar==null) return;
        int m=bar.metres(),bx=mapX+6,by=mapY+mapSize-8;
        String text=(m>=1000?m/1000+" km":m+" m")+(cam.regional()?"":" at centre");
        int width=font.width(text);
        float scale=Math.min((float)preferences.uiScale,(mapSize-12f)/Math.max(1,width));
        int top=by-4-(int)Math.ceil(font.lineHeight*scale);
        // Keep both the lettering and the ticks legible over snow, ice and clouds.
        g.fill(bx-2,top-2,bx+Math.max(bar.width(),(int)Math.ceil(width*scale))+2,by+4,0xc0101c24);
        g.fill(bx,by,bx+bar.width(),by+2,0xffe8f0f2);
        g.fill(bx,by-3,bx+1,by+2,0xffe8f0f2);
        g.fill(bx+bar.width()-1,by-3,bx+bar.width(),by+2,0xffe8f0f2);
        g.pose().pushMatrix();g.pose().translate(bx,top);g.pose().scale(scale,scale);
        g.text(font,text,0,0,0xffe8f0f2,false);
        g.pose().popMatrix();
    }

    // Measure in GUI pixels after reserving the swatch, column gutter and right margin.
    // Continuations align with the label. A long word can still break at a glyph.
    private int legendText(GuiGraphicsExtractor g,String text,int x,int y,int room,int color,boolean scaled) {
        float scale=scaled?(float)preferences.uiScale:1;
        int limit=(int)(room/scale),step=(int)Math.ceil(11*scale);
        while(!text.isEmpty()&&y+step<=height-34) {
            String line=font.plainSubstrByWidth(text,limit);
            if(line.isEmpty()) return height;
            if(line.length()<text.length()&&text.charAt(line.length())!=' ') {
                int space=line.lastIndexOf(' ');
                if(space>0) line=line.substring(0,space);
            }
            if(scaled) label(g,line,x,y,color);
            else g.text(font,line,x,y,color,false);
            y+=step;
            text=text.substring(line.length()).stripLeading();
        }
        return text.isEmpty()?y:height;
    }
    private void label(GuiGraphicsExtractor g,String text,int x,int y,int color) {
        float scale=(float)preferences.uiScale;
        if(Math.abs(scale-1)<1e-3) {g.text(font,text,x,y,color,false);return;}
        g.pose().pushMatrix();g.pose().translate(x,y);g.pose().scale(scale,scale);g.text(font,text,0,0,color,false);g.pose().popMatrix();
    }
    private void globeCentre(GuiGraphicsExtractor g,String text) {
        int x=mapX+4,y=mapY+3,width=font.width(text);
        // Match the scale bar, leaving the top-right compass clear even at maximum UI scale.
        float scale=Math.min((float)preferences.uiScale,(mapSize-42f)/Math.max(1,width));
        g.fill(x-2,y-2,x+(int)Math.ceil(width*scale)+2,y+(int)Math.ceil(font.lineHeight*scale)+2,0xc0101c24);
        g.pose().pushMatrix();g.pose().translate(x,y);g.pose().scale(scale,scale);
        g.text(font,text,0,0,0xffe8f0f2,false);
        g.pose().popMatrix();
    }
    private void overlays(GuiGraphicsExtractor g,int mouseX,int mouseY) {
        localWind="";
        var cam=shownCamera!=null?shownCamera:rasterCamera();double toGui=mapSize/(double)textureSize;
        g.enableScissor(mapX,mapY,mapX+mapSize,mapY+mapSize);
        int playerX=0,playerY=0;
        double[] player=null;
        occupied=0;
        if(preferences.showPlayer&&minecraft.player!=null) {
            player=WrappedMap.screen(textureSize,cam,minecraft.player.getX(),minecraft.player.getZ(),drawnChart);
            if(player[3]>0) {
                playerX=mapX+(int)Math.round(player[0]*toGui);
                playerY=mapY+(int)Math.round(player[1]*toGui);
                occupiedX[0]=playerX;occupiedY[0]=playerY;occupied=1;
            }
        }
        int firstWeather=occupied;
        if(pocket) atlasPins(g,cam);
        else drawStorms(g,cam,toGui,occupied!=0);
        if(pocket) {
            if(player!=null&&player[3]>0) ink.heading(g,playerX,playerY,Math.toRadians(minecraft.player.getYRot()));
            atlasLettering(g,cam,player);
            g.disableScissor();return;
        }
        if(player!=null&&player[3]>0) {
            double yaw=Math.toRadians(minecraft.player.getYRot());
            var pose=g.pose();
            pose.pushMatrix();pose.translate(playerX,playerY);
            if(cam.regional()) pose.rotate((float)(yaw+Math.PI*.5));
            else {
                // Fold the origin first. The one-block heading tangent stays on this face.
                double[] next=MapRaster.screen(textureSize,cam,WrappedMap.offset(cam,minecraft.player.getX())-Math.sin(yaw),
                        WrappedMap.offset(cam,minecraft.player.getZ())+Math.cos(yaw),cam.sea()+8,drawnChart);
                pose.rotate((float)Math.atan2(next[1]-player[1],next[0]-player[0]));
            }
            float factor=(float)preferences.style.markerScale();
            pose.scale(factor,factor);
            int accent=preferences.style.player();
            for(int dx=-3;dx<=4;dx++) {
                int r=(4-dx)/2+1;
                g.fill(dx-1,-r-1,dx+2,r+1,0xff0c202a);
            }
            for(int dx=-3;dx<=4;dx++) {
                int r=(4-dx)/2+1;
                g.fill(dx,-r,dx+1,r,dx>1?0xffffffff:accent);
            }
            pose.popMatrix();
        }
        // Compass: north is wherever the ground a little north of the centre projects to.
        double[] c=MapRaster.screen(textureSize,cam,cam.centerX(),cam.centerZ(),cam.sea());
        double[] n=MapRaster.screen(textureSize,cam,cam.centerX(),cam.centerZ()-Math.max(1,cam.span()*.05),cam.sea());
        double angle=Math.atan2(n[1]-c[1],n[0]-c[0]);if(!Double.isFinite(angle)) angle=-Math.PI/2;
        int ox=mapX+mapSize-18,oy=mapY+18;
        if(cam.regional()) g.fill(ox-13,oy-13,ox+14,oy+14,0x90101c24);
        else g.fill(ox-15,oy-15,ox+16,oy+16,0xe8101c24);
        String[] letters={"N","E","S","W"};
        for(int i=0;i<4;i++) {
            double a=angle+i*Math.PI/2;
            for(int r=2;r<8;r++) g.fill(ox+(int)Math.round(Math.cos(a)*r),oy+(int)Math.round(Math.sin(a)*r),ox+(int)Math.round(Math.cos(a)*r)+1,oy+(int)Math.round(Math.sin(a)*r)+1,i==0?0xffff6a5c:0xffb8c8cf);
            g.text(font,letters[i],ox+(int)Math.round(Math.cos(a)*10)-2,oy+(int)Math.round(Math.sin(a)*10)-3,i==0?0xffff6a5c:0xffd8e6ea,false);
        }
        if(preferences.labels) {
            if(cam.regional() || mapSize >= 240) {
                drawScale(g,cam);
                var center=MapInteraction.center(cam,camera);
                String text=String.format(Locale.ROOT,"Centre X %d Z %d",center.x(),center.z());
                if(cam.regional()) label(g,text,mapX+4,mapY+3,0xffafc5d1);
                else globeCentre(g,text);
            }
            // R476. Every name on the map is asked for, not drawn: MapLabels keeps them off each other and off the markers,
            // drops what will not fit rather than piling it up, and haloes what is left so it reads over shaded relief.
            // The player and the spawn come first, then waypoints, then other players.
            var requests=new ArrayList<MapLabels.Request>();
            int radius=(int)Math.round(4*preferences.style.markerScale());
            if(preferences.showPlayer&&minecraft.player!=null)
                request(requests,cam,toGui,minecraft.player.getX(),minecraft.player.getZ(),"You",preferences.style.player(),100,radius+2);
            // Pins are baked into the last uploaded texture. A newer header
            // can withdraw a name now, but cannot move it ahead of its pin.
            var pins=MapAtlasPages.displayedMarkers(rendered?uploaded:null,terrain);
            if(pins!=null&&preferences.showSpawn&&pins.spawnKnown()&&terrain.spawnKnown())
                request(requests,cam,toGui,pins.spawnX(),pins.spawnZ(),"Spawn",preferences.style.spawn(),90,radius);
            if(preferences.showWaypoints&&rendered&&uploaded!=null&&uploaded.revision()==revision) for(var w:waypoints) {
                if(!w.dimension().equals(dimension())) continue;
                request(requests,cam,toGui,w.x(),w.z(),w.name(),w.color(),50,radius);
            }
            if(pins!=null&&preferences.showOthers) for(var other:pins.others()) {
                if(!MapAtlasPages.stillTracked(pins,terrain,other)) continue;
                request(requests,cam,toGui,other.x(),other.z(),other.name(),preferences.style.others(),10,radius);
            }
            placeNames(requests,cam);
            PlanetWeatherGlyphs.reserveLabels(requests,occupiedX,occupiedY,firstWeather,occupied);
            MapLabels.draw(new Canvas(g,font),MapLabels.place(requests,new MapLabels.Bounds(mapX,mapY,mapSize,mapSize),font::width));
        }
        g.disableScissor();
        if(place!=null) {
            drawPlaceCard(g);
            // The description covers the map, including any weather symbol under the pointer.
            if(overCard(mouseX,mouseY)) {system=null;stormHover=null;return;}
        }
        if(inside(mouseX,mouseY)) {
            var hoverPoint=pick(mouseX,mouseY,cam,toGui);
            var world=hoverPoint.terrain();
            String localPhase="";
            if(world!=null) {
                String hover=String.format(Locale.ROOT,"X %d  Z %d",(int)Math.floor(world[0]),(int)Math.floor(world[1]));
                var sample=sampleAt(world[0],world[1]);
                if(sample!=null&&preferences.atmosphere&&minecraft.level!=null&&view.topology()!=2
                        &&view.dimension().equals(dimension())) {
                    var reading=climate.hover(minecraft.level,view.side(),sample,(int)Math.floor(world[0]),(int)Math.floor(world[1]));
                    String local=reading.local();
                    localPhase=reading.phase();
                    localWind=reading.wind().fit((int)(136/(float)preferences.uiScale),font::width);
                    if(!local.isEmpty()&&font.width(hover+"   "+local)<=mapSize-6) hover+="   "+local;
                }
                conditions=hoverPoint.conditions(visibleSky,localPhase);
                if(stormHover!=null&&!localPhase.isEmpty()) system="Here  "+localPhase;
                else if(system!=null&&!localPhase.isEmpty()) system+="   "+localPhase;
                if(sample!=null) hover+="  "+sample.biome().replace("minecraft:","")+"  Y "+sample.height()+
                        (sample.has(AtlasSample.DEPTH_KNOWN)?"  depth "+(sample.height()-sample.floor())+" m":"");
                else hover+="  unexplored";
                g.text(font,font.plainSubstrByWidth(hover,mapSize-4),mapX+3,mapY+mapSize+3,0xfff0e9ce,false);
            }
        } else if(preferences.labels) {
            String help=cam.regional()?"Drag pan  Scroll zoom  G globe  R recentre  L layer  P pin"
                    :"Drag rotate  Scroll zoom  V 2D map  1-6 faces  R recentre";
            g.text(font,font.plainSubstrByWidth(help,mapSize),mapX,mapY+mapSize+3,0xff7f99a6,false);
        }
    }
    private final PlanetAtmosphereLayer sky=new PlanetAtmosphereLayer();
    private CompletableFuture<PlanetAtmosphereLayer.Frame> forecast;
    private PlanetAtmosphereLayer.Frame visibleSky;
    private Button skyButton,glowButton;
    private long skyRetry;
    private static String skyOption(String key,boolean enabled) {
        return Component.translatable("gui.realistic_worldgen.map."+key,
                Component.translatable(enabled?"options.on":"options.off")).getString();
    }
    private String skyLabel() {return skyOption(region()?"atmosphere":"clouds",preferences.atmosphere);}
    private String glowLabel() {return skyOption("glow",preferences.glow);}
    private void layoutSkyControls() {
        // The flat map keeps its original weather toggle. Only a globe has a halo.
        boolean flat=region();
        if(flat&&glowButton.isFocused()) setFocused(skyButton);
        glowButton.setVisible(!flat);
        glowButton.active=!flat;
        skyButton.setWidth(flat?140:80);
        skyButton.setMessage(Component.literal(skyLabel()));
    }
    private void toggleGlow() {
        if(region()) return;
        preferences.glow=!preferences.glow;
        invalidateRaster();
        glowButton.setMessage(Component.literal(glowLabel()));
        preferences.save();
    }
    private void toggleAtmosphere() {
        preferences.atmosphere=!preferences.atmosphere;
        preferences.save();
        skyButton.setMessage(Component.literal(skyLabel()));
    }

    // Globe turns and the switch into detail ride the terrain job. Subsequent regional sheets
    // use this independent slot, so a weather refresh never rereads the survey.
    private void updateSky(long now) {
        if(closed||worker.isShutdown()) return;
        if(forecast!=null&&forecast.isDone()) {
            try {
                var result=forecast.join();
                if(rendered) uploadSky(result,shownCamera);
            } catch(CompletionException|CancellationException e) {
                RealisticWorldgen.LOGGER.error("Cannot draw atmosphere",e);
                skyRetry=now+5_000_000_000L;
            }
            forecast=null;
        }
        if(!rendered||!preferences.atmosphere||forecast!=null||now<skyRetry||
                shownCamera==null||(!shownCamera.regional()&&frame!=null)) return;
        var target=shownCamera;
        var sample=sky.request(target,now);
        if(sample==null||sky.current(target,sample.data())) return;
        forecast=CompletableFuture.supplyAsync(()->sky.select(target,System.nanoTime())==sample
                ?sky.prepare(target,sample.data(),sample.received()):null,worker);
    }

    private int lastMouseX,lastMouseY;
    private MapRaster.Camera pickedCamera;
    private Hover picked;
    // A raised summit may displace the terrain hit or extend beyond the weather
    // sheet. Cache both rays for this displayed pose. Radar is on the plain cube.
    record Hover(double[] terrain,double[] sky) {
        static Hover at(int size,MapRaster.Camera cam,double x,double y,GlobeChart chart) {
            var ground=MapInteraction.pick(size,cam,x,y,chart);
            var air=ground!=null&&MapRaster.chartCompatible(cam,chart)&&cam.style().relief()>0
                    ?MapInteraction.pick(size,cam,x,y):ground;
            return new Hover(ground,air);
        }

        String conditions(PlanetAtmosphereLayer.Frame sheet,String phase) {
            return sky==null?skyAt(null,terrain,phase):skyAt(sheet,sky,phase);
        }
    }

    private Hover pick(int x,int y,MapRaster.Camera cam,double scale) {
        if(x!=lastMouseX||y!=lastMouseY||!cam.equals(pickedCamera)) {
            pickedCamera=cam;lastMouseX=x;lastMouseY=y;
            picked=Hover.at(textureSize,cam,(x-mapX)/scale,(y-mapY)/scale,drawnChart);
        }
        return picked;
    }

    private String conditions;
    private String system;
    private PlanetWeatherGlyphs.Readout stormHover;
    private final int[] occupiedX=new int[24],occupiedY=new int[24];
    private int occupied;
    private boolean reserve(int x,int y) {
        if(occupied>=occupiedX.length||x<mapX+7||y<mapY+7||x>=mapX+mapSize-7||y>=mapY+mapSize-7
                ||(x>mapX+mapSize-40&&y<mapY+40)) return false;
        for(int i=0;i<occupied;i++)
            if(Math.abs(occupiedX[i]-x)<21&&Math.abs(occupiedY[i]-y)<21) return false;
        occupiedX[occupied]=x;occupiedY[occupied++]=y;
        return true;
    }

    private void drawStorms(GuiGraphicsExtractor g,MapRaster.Camera cam,double toGui,boolean playerVisible) {
        conditions=null;system=null;stormHover=null;visibleSky=null;
        var storms=sky.latest();
        if(!rendered||!preferences.atmosphere||storms==null||!dimension().equals(storms.dimension())) return;
        long now=System.nanoTime();
        visibleSky=sky.draw(g,cam,mapX,mapY,mapSize,now);
        if(visibleSky==null) return;
        var data=visibleSky.data();
        double since=(now-visibleSky.received())/1e9;
        double seconds=data.ageTicks()/20.0+since;
        for(int i=0;i<data.stormCount()+data.pressureCount()&&occupied<occupiedX.length;i++) {
            var storm=i<data.stormCount()?data.storm(i):null;
            var pressure=storm==null?data.pressure(i-data.stormCount()):null;
            double vx=storm!=null?storm.vx():pressure.vx(),vz=storm!=null?storm.vz():pressure.vz();
            double wx=PlanetMapCloudOverlayPolicy.drift(storm!=null?storm.x():pressure.x(),vx,data.ageTicks(),since);
            double wz=PlanetMapCloudOverlayPolicy.drift(storm!=null?storm.z():pressure.z(),vz,data.ageTicks(),since);
            if(storm!=null&&storm.vortex()) footprint(g,cam,wx,wz,storm);
            var pos=PlanetWeatherGlyphs.project(cam,textureSize,wx,wz,cam.sea());
            if(pos==null||pos[3]<=0) continue;
            int x=mapX+(int)Math.round(pos[0]*toGui),y=mapY+(int)Math.round(pos[1]*toGui);
            boolean selected=stormHover==null&&system==null
                    &&PlanetWeatherGlyphs.hit(cursorX-mapX,cursorY-mapY,mapSize,x-mapX,y-mapY);
            if(!reserve(x,y)) {
                // The nearest vortex comes first. Keep its centre and footprint in world space,
                // moving only the glyph when the player would otherwise hide it.
                if(!playerVisible||storm==null||!storm.vortex()) continue;
                // Only a hazard directly behind the player can be inspected
                // without a drawn icon or leader. A rejected neighbour cannot steal hover.
                if(selected&&Math.abs(x-occupiedX[0])<=9&&Math.abs(y-occupiedY[0])<=9)
                    stormHover=PlanetWeatherGlyphs.readout(storm,seconds);
                int target=HazardMarker.calloutY(x-mapX,y-mapY,occupiedX[0]-mapX,occupiedY[0]-mapY,mapSize)+mapY;
                if(target==y||!reserve(x,target)) continue;
                int end=target+(target<y?6:-6);
                int from=Math.min(y,end),to=Math.max(y,end)+1;
                g.fill(x-1,from,x+2,to,0xdd10182c);
                g.fill(x,from,x+1,to,0xfffff4dd);
                y=target;
                selected|=PlanetWeatherGlyphs.hit(cursorX-mapX,cursorY-mapY,mapSize,x-mapX,y-mapY);
            }
            double heading=PlanetWeatherGlyphs.heading(cam,textureSize,wx,wz,pos,vx,vz,seconds);
            if(Double.isFinite(heading))
                PlanetWeatherGlyphs.motion(g,x,y,heading,PlanetWeatherGlyphs.severe(storm));
            if(storm!=null) {
                PlanetWeatherGlyphs.draw(g,x,y,storm.kind(),storm.flash()>0);
                if(selected&&stormHover==null&&system==null) stormHover=PlanetWeatherGlyphs.readout(storm,seconds);
            } else {
                g.text(font,pressure.high()?"H":"L",x-3,y-4,pressure.high()?0xffffd27a:0xff93dcff,true);
                if(selected&&system==null) system=String.format(Locale.ROOT,"%s  %+.1f hPa",pressure.high()?"High":"Low",pressure.hpa());
            }
        }
    }

    // Project a sparse contour of the reported wind radius. Never enlarge a sub-pixel
    // funnel to icon size or draw a line across a seam or the far side of the globe.
    private void footprint(GuiGraphicsExtractor g, MapRaster.Camera cam, double wx, double wz, AtmosphereMapPackets.Storm s) {
        double pixels=s.radius()*mapSize/(cam.regional()?cam.span():cam.side()/(cam.zoom()*2));
        if(pixels<9) return;
        int color=s.kind()==AtmosphereMapPackets.CYCLONE?0xffff91af:
                s.kind()==AtmosphereMapPackets.WATERSPOUT?0xff52f0ff:0xffffa56a;
        int steps=Math.clamp((int)pixels,16,64);
        double half=cam.side()*.5;
        for(int i=0;i<steps;i++) {
            double angle=i*(Math.PI*2/steps);
            double dx=s.radius()*Math.cos(angle),dz=s.radius()*Math.sin(angle);
            double x=wx+dx,z=wz+dz;
            if(cam.surface().wrapsX()&&Math.abs(dx)>half) continue;
            if(cam.surface().wrapsZ()&&Math.abs(dz)>half) continue;
            var p=PlanetWeatherGlyphs.project(cam,mapSize,x,z,cam.sea()+8);
            if(p==null||p[3]<=0) continue;
            int u=mapX+(int)Math.round(p[0]),v=mapY+(int)Math.round(p[1]);
            g.fill(u-1,v-1,u+2,v+2,0x9010182c);
            g.fill(u,v,u+1,v+1,color);
        }
    }

    static String skyAt(PlanetAtmosphereLayer.Frame sheet,double[] point,String localPhase) {
        if(point==null) return null;
        String reading=sheet==null?null:sheet.describe(point[0],point[1],localPhase);
        // The local window can identify freezing rain before radar covers the pointer.
        return reading==null&&!localPhase.isEmpty()?localPhase:reading;
    }

    // ---------------------------------------------------------------- R476: what is at a place

    /** The place last clicked and the card drawn for it, laid out each frame and hit-tested from the last frame's layout
     *  (which only moves when the description does). Built once on the click, never per frame. */
    private PlaceDescription place;
    private PlaceDescription.Card placeCard;
    private double placeAnchorX,placeAnchorY,pressX,pressY;
    private boolean pressDragged;
    /** The map's own drawing surface for the shared, pure map views. */
    private record Canvas(GuiGraphicsExtractor g,net.minecraft.client.gui.Font font) implements LoadingView.Canvas {
        @Override public void fill(int x0,int y0,int x1,int y1,int argb) {g.fill(x0,y0,x1,y1,argb);}
        @Override public void text(String text,int x,int y,int argb) {g.text(font,text,x,y,argb,false);}
        @Override public int width(String text) {return font.width(text);}
        @Override public void map(int x,int y,int size) {}
    }
    private SpawnPickView.Rect mapRect() {return new SpawnPickView.Rect(mapX,mapY,mapSize,mapSize);}
    /** The biome's own name where the language file has one, else its id made readable. */
    private String biomeName(String id) {
        int colon=id.indexOf(':');
        String key="biome."+(colon<0?"minecraft":id.substring(0,colon))+"."+id.substring(colon+1).replace('/','.');
        String name=Component.translatable(key).getString();
        return name.equals(key)?PlaceDescription.pretty(id):name;
    }
    private void describeAt(double screenX,double screenY) {
        var world=worldAt(screenX,screenY);
        if(world==null) {place=null;placeCard=null;return;}
        int x=(int)Math.floor(world[0]),z=(int)Math.floor(world[1]);
        var sample=sampleAt(world[0],world[1]);
        int sea=view==null?63:view.seaLevel();
        place=PlaceDescription.of(sample,x,z,sea,sample==null?"Unsurveyed":biomeName(sample.biome()),true,view!=null&&view.debug());
        placeCard=null;placeAnchorX=screenX;placeAnchorY=screenY;
    }
    private void drawPlaceCard(GuiGraphicsExtractor g) {
        var canvas=new Canvas(g,font);
        placeCard=PlaceDescription.card(canvas,place,mapRect(),placeAnchorX,placeAnchorY,null);
        PlaceDescription.draw(canvas,placeCard,place,null);
    }
    private boolean region() {return camera.mode()==MapCamera.Mode.REGION;}
    private AtlasSample sampleAt(double x,double z) {
        // A newer page can arrive before its first raster. Pick from the visible terrain.
        if(!rendered||view==null||uploaded==null||!(uploaded.atlas() instanceof AtlasPackets.View shown)
                ||shown.side()!=view.side()||shown.topology()!=view.topology()||shown.debug()!=view.debug()
                ||shown.shared()!=view.shared()||!shown.dimension().equals(dimension())) return null;
        return MapInteraction.sample(shown.points(),shown.side(),shown.level(),x,z);
    }
    /** One name, if the point it names is on the visible side of the planet. */
    private void request(java.util.List<MapLabels.Request> out,MapRaster.Camera cam,double toGui,double x,double z,
                         String name,int color,int priority,int radius) {
        if(name==null||(!pocket&&name.isBlank())) return;
        double[] p=WrappedMap.screen(textureSize,cam,x,z,drawnChart);
        if(p[3]<=0) return;
        out.add(new MapLabels.Request(mapX+p[0]*toGui,mapY+p[1]*toGui,name,color,priority,radius));
    }
    private boolean overCard(double x,double y) {
        return place!=null&&placeCard!=null&&placeCard.frame().contains(x,y);
    }
    private boolean inside(double x,double y) {return x>=mapX&&x<mapX+mapSize&&y>=mapY&&y<mapY+mapSize;}
    private double[] worldAt(double x,double y) {
        // Match hover's division exactly. Multiplying by the reciprocal can
        // move the centre a fraction of a texel and change longitude at a pole.
        double toGui=mapSize/(double)textureSize;
        var shown=drawnCamera!=null?drawnCamera:rasterCamera();
        return MapInteraction.pick(textureSize,shown,(x-mapX)/toGui,(y-mapY)/toGui,drawnChart);
    }
    private void cancelGlobeGesture() {
        if(spin.held()) {
            dragging=false;
            setDragging(false);
        }
        spin.cancel();
    }
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean doubleClick) {
        if(event.button()!=1||doubleClick||!inside(event.x(),event.y())||overCard(event.x(),event.y()))
            cancelGlobeGesture();
        if(editingLabel()) {
            if(lettering.input.isMouseOver(event.x(),event.y())) lettering.input.mouseClicked(event,doubleClick);
            else lettering.cancel();
            return true;
        }
        if(pocket&&event.button()==1) {
            if(lettering.begin(event,font,book)) return true;
            if(book.underCompass((int)event.x(),(int)event.y())) {recenter();return true;}
            if(hovered!=null&&inside(event.x(),event.y())) {
                highlight=hovered.equals(highlight)?null:hovered;
                return true;
            }
            highlight=null;
            int command=book.command(event.x(),event.y());
            if(command>=0) {
                if(command==6||command==7) keyPage=Math.floorMod(keyPage+(command==6?-1:1),book.pages());
                else if(command==5) toggleAtlasLabels();
                else if(command==4) minerals.mode=minerals.mode.next();
                else if(command==3) onClose();
                else if(command==1) recenter();
                else navigate(0,0,command==2?1:-1,.5,.5,preferences.animate());
                dirty=true;
                return true;
            }
        }
        // R476: the description card is above the map. Its close box shuts it; a press anywhere else on it is swallowed
        // rather than starting a drag of the planet underneath.
        if(overCard(event.x(),event.y())) {
            if(event.button()==1&&placeCard.close().contains(event.x(),event.y())) {place=null;placeCard=null;}
            return true;
        }
        if(inside(event.x(),event.y())) {
            if(event.button()==1&&doubleClick) {var w=worldAt(event.x(),event.y());if(w!=null) {camera.lookAt(w[0],w[1],preferences.animate());dirty=true;}return true;}
            if(event.button()==1) {
                if(!pocket&&!region()) spin.grab(camera,drawnCamera,System.nanoTime());
                dragging=true;setDragging(true);pressX=event.x();pressY=event.y();pressDragged=false;return true;
            }
            if(event.button()==3) {
                if(pocket&&book.underCompass((int)event.x(),(int)event.y())) return true;
                if(event.hasShiftDown()) removeWaypointNear(event.x(),event.y());
                else {
                    var w=worldAt(event.x(),event.y());
                    if(w!=null) addWaypoint(w[0],w[1]);
                }
                return true;
            }
        }
        return super.mouseClicked(event,doubleClick);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if(event.button()==1&&dragging) {
            if(pressDragged&&frame!=null&&region()) pendingPreview.release(rasterCamera(),camera.targetSpan());
            if(spin.held()) spin.release(System.nanoTime(),pressDragged&&preferences.animate());
            dragging=false;
            setDragging(false);
            if(!pocket&&!pressDragged&&inside(event.x(),event.y())) describeAt(event.x(),event.y());
            return true;
        }
        return super.mouseReleased(event);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy) {
        if(event.button()==1&&dragging) {
            if(!pressDragged) {
                highlight=null;
                dx=event.x()-pressX;
                dy=event.y()-pressY;
                if(Math.hypot(dx,dy)<=3) return true;
                pressDragged=true;
                place=null;placeCard=null;
            }
            if(spin.held()) spin.drag(camera,dx,dy,mapSize,preferences.sensitivity,System.nanoTime());
            else MapInteraction.drag(camera,dx,dy,mapSize,preferences.sensitivity);
            dirty=true;
            return true;
        }
        return super.mouseDragged(event,dx,dy);
    }
    private void navigate(double dx,double dz,double zoom,double fx,double fy,boolean animate) {
        cancelGlobeGesture();
        if(zoom!=0) MapInteraction.zoomAt(camera,zoom,preferences.zoomSensitivity,fx,fy,animate);
        if(dx!=0||dz!=0) camera.nudge(MapInteraction.horizontal(camera,dx),dz,preferences.sensitivity,animate);
        zoomFinish.input(camera,animate&&zoom!=0&&dx==0&&dz==0,System.nanoTime());
        snappedMotion.pending(animate);
        if(!animate) instantMotion.note(rasterCamera(),System.nanoTime());
    }
    @Override public boolean mouseScrolled(double x,double y,double scrollX,double scrollY) {
        if(editingLabel()||overCard(x,y)) return true;
        if(inside(x,y)) {
            if(place!=null) {place=null;placeCard=null;}
            // Trackpads deliver two-finger scroll, and on macOS pinch, through this same event; there is no separate pinch input.
            navigate(-scrollX*.5,0,scrollY,(x-mapX)/mapSize,(y-mapY)/mapSize,preferences.animate());
            dirty=true;return true;
        }
        return super.mouseScrolled(x,y,scrollX,scrollY);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        cancelGlobeGesture();
        if(editingLabel()) {
            if(event.isEscape()) lettering.cancel();
            else if(event.key()==InputConstants.KEY_RETURN||event.key()==InputConstants.KEY_NUMPADENTER) lettering.save();
            else lettering.input.keyPressed(event);
            return true;
        }
        if(pocket&&event.key()==InputConstants.KEY_L) {toggleAtlasLabels();return true;}
        if(event.isEscape()&&place!=null) {place=null;placeCard=null;return true;}
        boolean animate=preferences.animate();
        int key=event.key();
        if(pocket&&key==InputConstants.KEY_J) {
            var target=minerals.nextChart(dimension(),event.hasShiftDown());
            if(target!=null) {
                highlight=null;
                place=null;
                placeCard=null;
                focus(target.x()+.5,target.z()+.5,384);
                return true;
            }
        }
        if(pocket&&key==InputConstants.KEY_O) {minerals.mode=minerals.mode.next();return true;}
        if(pocket&&(key==InputConstants.KEY_V||key==InputConstants.KEY_G
                ||key==InputConstants.KEY_T)) return super.keyPressed(event);
        if(!pocket&&key>=InputConstants.KEY_1&&key<=InputConstants.KEY_6) {camera.selectFace(key-InputConstants.KEY_1,animate);dirty=true;return true;}
        switch(key) {
            case InputConstants.KEY_R,InputConstants.KEY_HOME -> recenter();
            case InputConstants.KEY_V -> camera.toggleView(animate);
            case InputConstants.KEY_G -> setView(MapCamera.Mode.GLOBE);
            case InputConstants.KEY_L -> cycleLayer(event.hasShiftDown()?-1:1);
            case InputConstants.KEY_O -> openSettings();
            case InputConstants.KEY_T -> toggleAtmosphere();
            case InputConstants.KEY_P -> {
                if(overCard(cursorX,cursorY)) return true;
                if(inside(cursorX,cursorY)) {
                    var w=worldAt(cursorX,cursorY);
                    if(w!=null) {addWaypoint(w[0],w[1]);return true;}
                    // A blank flat margin is not a request for a centre pin.
                    if(drawnCamera==null?region():drawnCamera.regional()) return true;
                }
                addCenterWaypoint();
            }
            case InputConstants.KEY_DELETE,InputConstants.KEY_BACKSPACE -> {
                if(overCard(cursorX,cursorY)) return true;
                if(inside(cursorX,cursorY)) removeWaypointNear(cursorX,cursorY);
            }
            case InputConstants.KEY_EQUALS,InputConstants.KEY_ADD,InputConstants.KEY_PAGEUP -> navigate(0,0,1,.5,.5,animate);
            case InputConstants.KEY_MINUS,org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_KP_MINUS,InputConstants.KEY_PAGEDOWN -> navigate(0,0,-1,.5,.5,animate);
            case InputConstants.KEY_LEFT,InputConstants.KEY_A -> navigate(-1,0,0,.5,.5,animate);
            case InputConstants.KEY_RIGHT,InputConstants.KEY_D -> navigate(1,0,0,.5,.5,animate);
            case InputConstants.KEY_UP,InputConstants.KEY_W -> navigate(0,-1,0,.5,.5,animate);
            case InputConstants.KEY_DOWN,InputConstants.KEY_S -> navigate(0,1,0,.5,.5,animate);
            default -> {return super.keyPressed(event);}
        }
        dirty=true;return true;
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {minecraft.gui.setScreen(parent);}
    /** Called when replaced by another screen too; settings return here, so only a real close releases the texture. */
    @Override public void removed() {
        cancelGlobeGesture();
        closed=true;
        // The receiver only accepts pages while this screen is visible. Stop
        // the unfinished stream and request a fresh first page on settings return.
        if(pendingKeys.remove(token)!=null) {
            var connection=minecraft.getConnection();
            if(connection!=null&&connection.getConnection().isConnected()&&ClientPlayNetworking.canSend(AtlasPackets.Cancel.TYPE))
                ClientPlayNetworking.send(new AtlasPackets.Cancel(token));
            token++;requestedKey=null;checking=null;
        }
        if(openingSettings) {
            openingSettings=false;
            // Replies can be dropped while hidden. Retry at the existing per-connection gate.
            if(stormReplies.pending()) {stormReplies.retire();stormRequestSpan=-1;}
            return;
        }
        releaseMap();
    }
    void releaseMap() {
        shorelines.clear();
        placeIndex.clear();
        frame=null;forecast=null;sparePixels=null;ink=null;
        view=terrain=null;shownKey=requestedKey=null;incoming.begin(null);
        stormReplies.retire();stormRequestSpan=-1;
        worker.shutdownNow();sky.close();if(texture!=null) {texture.close();texture=null;}
        if(gamepad!=0) {SDLGamepad.SDL_CloseGamepad(gamepad);gamepad=0;}
    }
    @Override public void added() {
        checkGrants();
        // Vanilla dialogs can restore the exact screen that removed() shut down.
        if(worker.isShutdown()) {worker=newWorker();token++;}
        closed=false;
    }
}
