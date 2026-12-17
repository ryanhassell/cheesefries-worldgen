package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.core.registries.Registries;
import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.sdl.SDLGamepad;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLStdinc;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.*;
import java.util.*;
import java.util.concurrent.*;

/** Server-fed survey viewer. Rendering has no dependency on PlanetModel or the world seed.
 *
 *  The camera lives in {@link MapCamera}; this class only turns input into camera calls, keeps the atlas view
 *  requested at the level of detail the camera needs, and uploads one fixed-size texture prepared off-thread. */
public final class PlanetMapScreen extends Screen {
    /** GPU budget: one RGBA texture, at most 1024 x 1024 (4 MiB), whatever the planet size. */
    public static final int MAX_TEXTURE=MapRaster.MAX_TEXTURE;
    private static final Identifier TEXTURE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"planet_map");
    /** Recent complete views, bounded to 12 views and 16,384 points (a few MiB), shared across openings and cleared on disconnect. */
    static final BoundedCache<String,AtlasPackets.View> VIEWS=new BoundedCache<>(12,16384,v->Math.max(1,v.points().size()));
    public record FrameStats(int frames,long openToFirstFrameNanos,long maxRasterNanos,long maxUploadNanos,long lastRasterNanos) {}
    private final Screen parent;
    private final MapPreferences preferences=new MapPreferences();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"planet-map-mesh");t.setDaemon(true);return t;});
    private final long opened=System.nanoTime();
    private DynamicTexture texture;
    private int textureSize;
    private CompletableFuture<RenderedFrame> frame;
    private MapRaster.Camera shownCamera;
    private record RenderedFrame(int[] pixels,int size,MapRaster.Camera camera) {}
    private MapCamera camera=new MapCamera(MapProjection.bounded(16384));
    private AtlasPackets.View view;
    private AtmosphereMapPackets.State storms;
    private final List<AtlasStore.Cell> incoming=new ArrayList<>();
    private int expectedPage;
    private final Map<Integer,String> pendingKeys=new HashMap<>();
    private String shownKey,requestedKey,candidateKey;
    private MapRaster.Layer layer=MapRaster.Layer.RELIEF;
    private boolean dirty=true,closed,rendered,dragging;
    private int requestMode=AtlasPackets.VIEW;
    private long lastRequest,lastStormRequest,lastStormRequestTick=Long.MIN_VALUE,lastStormReceived,candidateSince,lastFrame,lastUpdate=System.nanoTime();
    private int stormRequestX=Integer.MIN_VALUE,stormRequestZ=Integer.MIN_VALUE,stormRequestSpan=-1;
    // A reopened screen must not accept late pages or weather packets from the previous screen's token sequence.
    private int token=ThreadLocalRandom.current().nextInt(1,1_000_000_000),
            stormToken=ThreadLocalRandom.current().nextInt(1,1_000_000_000),acceptedStormToken=stormToken,
            mapX,mapY,mapSize,frames;
    private long firstFrame,maxRaster,maxUpload,lastRaster;
    private double cursorX=-1,cursorY=-1;
    private byte[] previousButtons;
    private Button layerButton,globeButton,mapButton;
    private List<Waypoints.Waypoint> waypoints;
    private final List<String> statusLines=new ArrayList<>();
    public PlanetMapScreen(Screen parent) {super(Component.translatable("gui.realistic_worldgen.map"));this.parent=parent;}
    @Override protected void init() {
        if(waypoints==null) waypoints=new ArrayList<>(WaypointFile.load(minecraft));
        mapY=40;int bottom=height-44;mapSize=Math.max(64,Math.min(bottom-mapY,width-162));mapX=Math.max(6,(width-152-mapSize)/2);
        // The texture follows the map's physical pixel size up to the budget, so compact windows do not pay for 1024 squared.
        int physical=minecraft.getWindow().getGuiScale()*mapSize;
        int wanted=physical>=512?MAX_TEXTURE:physical>=256?512:256;
        if(texture==null||textureSize!=wanted) {
            if(texture!=null) minecraft.getTextureManager().release(TEXTURE);
            textureSize=wanted;texture=new DynamicTexture("Realistic Worldgen explored atlas",textureSize,textureSize,true);
            minecraft.getTextureManager().register(TEXTURE,texture);rendered=false;shownCamera=null;
        }
        int sx=width-146;
        layerButton=button(layerLabel(),sx,40,140,this::cycleLayer,"gui.realistic_worldgen.map.tooltip.layer");
        globeButton=button(Component.translatable("gui.realistic_worldgen.map.globe").getString(),sx,63,68,
                ()->setView(MapCamera.Mode.GLOBE),"gui.realistic_worldgen.map.tooltip.globe");
        mapButton=button(Component.translatable("gui.realistic_worldgen.map.flat").getString(),sx+72,63,68,
                ()->setView(MapCamera.Mode.REGION),"gui.realistic_worldgen.map.tooltip.flat");
        String[] faces=faceNames();
        for(int face=0;face<6;face++) {
            final int selected=face;
            button(faces[face],sx+(face%3)*47,87+(face/3)*20,46,()->{camera.selectFace(selected,preferences.animate());dirty=true;},"gui.realistic_worldgen.map.tooltip.face").setHeight(18);
        }
        int bx=6;
        button(Component.translatable("gui.realistic_worldgen.map.near").getString(),bx,height-26,58,this::nearYou,"gui.realistic_worldgen.map.tooltip.near");bx+=62;
        button(Component.translatable("gui.realistic_worldgen.map.waypoint").getString(),bx,height-26,70,()->addWaypoint(camera.centerX(),camera.centerZ()),"gui.realistic_worldgen.map.tooltip.waypoint");bx+=74;
        button(Component.translatable("gui.realistic_worldgen.map.rebuild").getString(),bx,height-26,58,()->{requestMode=AtlasPackets.REBUILD;lastRequest=0;},"gui.realistic_worldgen.map.tooltip.rebuild");bx+=62;
        button(Component.translatable("gui.realistic_worldgen.map.settings").getString(),bx,height-26,58,this::openSettings,"gui.realistic_worldgen.map.tooltip.settings");
        addRenderableWidget(Button.builder(Component.translatable("gui.done"),b->onClose()).bounds(width-52,height-26,46,20).build());
        dirty=true;
    }
    private Button button(String text,int x,int y,int width,Runnable action,String tooltip) {
        return addRenderableWidget(Button.builder(Component.literal(text),b->action.run()).bounds(x,y,width,20).tooltip(Tooltip.create(Component.translatable(tooltip))).build());
    }
    private String[] faceNames() {
        if(view!=null&&view.topology()==2) return new String[]{"+X","-X","+Y","-Y","+Z","-Z"};
        return MapProjection.FACE_NAMES;
    }
    private String layerLabel() {return Component.translatable(layer.translationKey()).getString();}
    /** An explicit mode choice remains idempotent while an eased transition is still in flight. */
    private void setView(MapCamera.Mode mode) {
        camera.setMode(mode,preferences.animate());
        dirty=true;
    }
    private boolean openingSettings;
    private void openSettings() {openingSettings=true;minecraft.gui.setScreen(new PlanetMapSettingsScreen(this,preferences,()->{dirty=true;}));}
    public void receive(AtlasPackets.View packet) {
        if(closed||packet.token()!=token||minecraft.level==null||!minecraft.level.dimension().identifier().toString().equals(packet.dimension())) return;
        if(packet.page()==0) {
            incoming.clear();expectedPage=0;
            // Revoke an old scientific or shared view as soon as the server announces changed access.
            if(view!=null&&(view.debug()!=packet.debug()||view.shared()!=packet.shared())) {
                VIEWS.clear();view=null;shownKey=null;dirty=true;
            }
        }
        if(packet.page()!=expectedPage||incoming.size()+packet.points().size()>AtlasStore.MAX_POINTS) return;
        expectedPage++;
        for(var cell:packet.points()) {
            var sample=cell.sample();
            var biome=minecraft.level.registryAccess().lookupOrThrow(Registries.BIOME).getValue(Identifier.parse(sample.biome()));
            if(biome!=null) sample=sample.withBiomeColor(0xff000000|((sample.flags()&AtlasSample.WATER)!=0?biome.getWaterColor():biome.getGrassColor(sample.chunkX()*16+8,sample.chunkZ()*16+8)));
            incoming.add(new AtlasStore.Cell(sample,cell.explored()));
        }
        if(!packet.last()) return;
        // Only complete atlas pages replace the last complete map. Zooming must not briefly erase its terrain.
        var complete=packet.withPage(packet.page(),true,incoming);
        if(view!=null&&(view.debug()!=complete.debug()||view.shared()!=complete.shared())) {
            VIEWS.clear();view=null;shownKey=null;
        }
        boolean first=view==null,topologyChanged=first||view.side()!=complete.side()||view.topology()!=complete.topology();
        String key=pendingKeys.get(packet.token());
        view=complete;shownKey=key;
        if(topologyChanged) {adoptTopology(complete);storms=null;acceptedStormToken=stormToken;lastStormRequest=0;lastStormRequestTick=Long.MIN_VALUE;}
        if(key!=null) VIEWS.put(key,complete);
        if(!packet.debug()&&layer.scientific) {layer=MapRaster.Layer.RELIEF;layerButton.setMessage(Component.literal(layerLabel()));}
        if(first) recenterNow();
        dirty=true;
    }
    public void receiveStorms(AtmosphereMapPackets.State packet) {
        if(minecraft.level==null||!PlanetMapCloudOverlayPolicy.accept(closed,dimension(),acceptedStormToken,stormToken,
                storms==null?Long.MIN_VALUE:storms.weatherTick(),packet))return;
        storms=packet;acceptedStormToken=packet.token();lastStormReceived=System.nanoTime();
    }
    private void adoptTopology(AtlasPackets.View packet) {
        MapProjection.Surface surface=packet.topology()==1?MapProjection.wrapped(packet.side()):MapProjection.bounded(packet.side());
        if(packet.topology()==2) statusLines.add("Six-face display awaits the cube topology's face layout; shown with the bounded wrap.");
        var next=new MapCamera(surface);next.lookAt(camera.centerX(),camera.centerZ(),false);camera=next;
        if(minecraft!=null&&layerButton!=null) rebuildWidgets();
    }
    public AtlasPackets.View receivedView() {return view;}
    public boolean hasRendered() {return rendered;}
    public boolean isRegional() {return camera.mode()==MapCamera.Mode.REGION;}
    public MapCamera camera() {return camera;}
    public MapRaster.Layer layer() {return layer;}
    public List<Waypoints.Waypoint> waypoints() {return List.copyOf(waypoints);}
    public int textureSize() {return textureSize;}
    /** Puts the view on a place at a given width of ground, immediately; used by runtime tests to frame evidence. */
    public void focus(double x,double z,double span) {camera.setMode(MapCamera.Mode.REGION,false);camera.lookAt(x,z,false);camera.zoomTo(span,false);dirty=true;}
    /** Map area in GUI coordinates: x, y, size. */
    public int[] mapBounds() {return new int[]{mapX,mapY,mapSize};}
    public static int cachedViews() {return VIEWS.size();}
    public FrameStats frameStats() {return new FrameStats(frames,firstFrame,maxRaster,maxUpload,lastRaster);}
    private void recenter() {
        if(minecraft.player!=null) camera.lookAt(minecraft.player.getX(),minecraft.player.getZ(),preferences.animate());
        dirty=true;
    }
    /** Recentres on the player and eases into a 256 m regional view. */
    private void nearYou() {camera.setMode(MapCamera.Mode.REGION,preferences.animate());recenter();camera.zoomTo(256,preferences.animate());}
    private void recenterNow() {if(minecraft.player!=null) camera.lookAt(minecraft.player.getX(),minecraft.player.getZ(),false);dirty=true;}
    private void cycleLayer(int direction) {
        var values=MapRaster.Layer.values();
        do {layer=values[Math.floorMod(layer.ordinal()+direction,values.length)];}
        while(layer.scientific&&(view==null||!view.debug()));
        layerButton.setMessage(Component.literal(layerLabel()));dirty=true;
    }
    private void cycleLayer() {cycleLayer(1);}
    private String dimension() {return minecraft.level==null?"minecraft:overworld":minecraft.level.dimension().identifier().toString();}
    private void addWaypoint(double x,double z) {
        if(waypoints.size()>=Waypoints.MAX) return;
        int[] colours={0xfff08bd8,0xff56b4e9,0xfff0e442,0xff009e73,0xffe69f00,0xffcc79a7};
        waypoints.add(new Waypoints.Waypoint("Waypoint "+(waypoints.size()+1),dimension(),(int)Math.floor(x),(int)Math.floor(z),colours[waypoints.size()%colours.length]));
        WaypointFile.save(minecraft,waypoints);dirty=true;
    }
    private void removeWaypointNear(double x,double z) {
        int index=Waypoints.nearest(waypoints,dimension(),x,z,camera.span()*.04);
        if(index>=0) {waypoints.remove(index);WaypointFile.save(minecraft,waypoints);dirty=true;}
    }
    @Override public void tick() {
        long now=System.nanoTime();
        if(preferences.controller) pollGamepad(now);
        if(ClientPlayNetworking.canSend(AtmosphereMapPackets.Request.TYPE)) {
            boolean whole=camera.mode()==MapCamera.Mode.GLOBE;
            var frame=PlanetMapCloudOverlayPolicy.frame(whole,view==null?0:view.topology(),camera.side(),
                    camera.centerX(),camera.centerZ(),camera.span());
            int span=frame.span(),cx=frame.centerX(),cz=frame.centerZ();
            long gameTick=minecraft.level==null?Long.MIN_VALUE:minecraft.level.getGameTime();
            boolean changed=cx!=stormRequestX||cz!=stormRequestZ||span!=stormRequestSpan;
            if(gameTick!=Long.MIN_VALUE&&PlanetMapCloudOverlayPolicy.requestDue(gameTick,lastStormRequestTick,changed)) {
                ClientPlayNetworking.send(new AtmosphereMapPackets.Request(++stormToken,cx,cz,span));
                lastStormRequest=now;lastStormRequestTick=gameTick;
                stormRequestX=cx;stormRequestZ=cz;stormRequestSpan=span;
            }
        }
        if(ClientPlayNetworking.canSend(AtlasPackets.Request.TYPE)&&now-lastRequest>350_000_000L) {
            int level=camera.atlasLevel();boolean whole=camera.requestsWholePlanet();int side=camera.side();
            int cx=whole?0:(int)camera.centerX(),cz=whole?0:(int)camera.centerZ();
            int[] origin=AtlasStore.viewOrigin(((side+31)/32)*2,cx,cz,level);
            String key=dimension()+"|"+side+"|"+level+"|"+origin[0]+"|"+origin[1];
            if(!key.equals(candidateKey)) {candidateKey=key;candidateSince=now;}
            if(!key.equals(shownKey)) {var cached=VIEWS.get(key);if(cached!=null&&view!=null&&cached.debug()==view.debug()&&cached.shared()==view.shared()) {view=cached;shownKey=key;dirty=true;}}
            boolean changed=!key.equals(requestedKey)||requestMode!=AtlasPackets.VIEW;
            boolean settled=now-candidateSince>=300_000_000L;
            if((changed||now-lastRequest>5_000_000_000L)
                    &&(requestMode!=AtlasPackets.VIEW||requestedKey==null||!changed||settled)) {
                // A slow fully revealed view may take longer than the retry interval. Retries keep the same token so they
                // cannot invalidate the work already producing this exact view; moving or changing mode still gets a new one.
                if(changed) {pendingKeys.clear();pendingKeys.put(++token,key);}
                else pendingKeys.putIfAbsent(token,key);
                ClientPlayNetworking.send(new AtlasPackets.Request(token,cx,cz,level,true,requestMode));
                requestMode=AtlasPackets.VIEW;requestedKey=key;lastRequest=now;
            }
        }
        if(globeButton!=null) globeButton.active=camera.targetMode()!=MapCamera.Mode.GLOBE;
        if(mapButton!=null) mapButton.active=camera.targetMode()!=MapCamera.Mode.REGION;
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
    private static boolean gamepadsReady,gamepadsFailed;
    private long gamepad;
    /** 26.3 (R267) replaced GLFW with SDL, which reads controllers only once its gamepad subsystem is started; Minecraft starts
     *  video alone. The first gamepad SDL reports is opened and read into GLFW's layout, sticks in -1 to 1 and triggers from -1
     *  released to 1 pulled, so the camera's mapping is unchanged. */
    private void pollGamepad(long now) {
        if(gamepadsFailed) return;
        if(!gamepadsReady) {
            if((SDLInit.SDL_WasInit(SDLInit.SDL_INIT_GAMEPAD)&SDLInit.SDL_INIT_GAMEPAD)==0&&!SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_GAMEPAD)) {
                gamepadsFailed=true;return;
            }
            gamepadsReady=true;
        }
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
        for(var action:camera.gamepad(axes,buttons,previousButtons,seconds,preferences.sensitivity)) switch(action) {
            case RECENTER -> recenter();
            case CLOSE -> onClose();
            case NEXT_LAYER -> cycleLayer(1);
            case TOGGLE_VIEW -> camera.toggleView(preferences.animate());
            case PREVIOUS_FACE -> camera.selectFace(Math.floorMod(camera.viewFace()-1,6),preferences.animate());
            case NEXT_FACE -> camera.selectFace((camera.viewFace()+1)%6,preferences.animate());
            case SETTINGS -> openSettings();
            case ADD_WAYPOINT -> addWaypoint(camera.centerX(),camera.centerZ());
        }
        previousButtons=buttons.clone();dirty=true;
    }
    private MapRaster.Camera rasterCamera() {
        int sea=view==null?63:view.seaLevel(),level=view==null?0:view.level();
        return MapRaster.Camera.of(camera,sea,layer,preferences.style,level);
    }
    private MapRaster.Scene scene(AtlasPackets.View snapshot) {
        var markers=new ArrayList<MapRaster.Marker>();var style=preferences.style;
        if(snapshot!=null) {
            if(preferences.showSpawn&&snapshot.spawnKnown()) markers.add(new MapRaster.Marker(snapshot.spawnX(),snapshot.spawnZ(),style.spawn(),MapRaster.Marker.Shape.SPAWN,0));
            if(preferences.showOthers) for(var other:snapshot.others()) markers.add(new MapRaster.Marker(other.x(),other.z(),style.others(),MapRaster.Marker.Shape.OTHER,0));
        }
        if(preferences.showWaypoints) for(var w:waypoints) if(w.dimension().equals(dimension())) markers.add(new MapRaster.Marker(w.x(),w.z(),w.color(),MapRaster.Marker.Shape.WAYPOINT,0));
        if(preferences.showPlayer&&minecraft.player!=null)
            markers.add(new MapRaster.Marker(minecraft.player.getX(),minecraft.player.getZ(),style.player(),MapRaster.Marker.Shape.PLAYER,minecraft.player.getYRot()));
        return new MapRaster.Scene(snapshot==null?List.of():snapshot.points(),markers);
    }
    private void scheduleFrame(long now) {
        if(frame!=null&&frame.isDone()) {
            try {
                var finished=frame.join();int[] pixels=finished.pixels();
                if(finished.size()==textureSize&&texture!=null) {
                    long start=System.nanoTime();var image=texture.getPixels();
                    for(int y=0;y<textureSize;y++) for(int x=0;x<textureSize;x++) image.setPixel(x,y,pixels[y*textureSize+x]);
                    texture.upload();long spent=System.nanoTime()-start;maxUpload=Math.max(maxUpload,spent);
                    if(!rendered) firstFrame=System.nanoTime()-opened;
                    rendered=true;shownCamera=finished.camera();frames++;
                }
            } catch(CompletionException e) {RealisticWorldgen.LOGGER.error("Cannot prepare planet map",e);}
            frame=null;
        }
        if(frame==null&&(dirty||camera.moving())&&now-lastFrame>40_000_000L&&texture!=null) {
            var cam=rasterCamera();var scene=scene(view);int size=textureSize;
            frame=CompletableFuture.supplyAsync(()->{
                long start=System.nanoTime();var pixels=MapRaster.render(size,cam,scene);
                long spent=System.nanoTime()-start;lastRaster=spent;maxRaster=Math.max(maxRaster,spent);return new RenderedFrame(pixels,size,cam);
            },worker);
            dirty=false;lastFrame=now;
        }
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
            long start=System.nanoTime();int[] pixels=MapRaster.render(textureSize,cam,new MapRaster.Scene(points,List.of()));
            long raster=System.nanoTime()-start;start=System.nanoTime();
            var image=texture.getPixels();for(int y=0;y<textureSize;y++) for(int x=0;x<textureSize;x++) image.setPixel(x,y,pixels[y*textureSize+x]);
            texture.upload();long upload=System.nanoTime()-start;
            int i=mode==MapCamera.Mode.GLOBE?0:2;result[i]=raster;result[i+1]=upload;
        }
        dirty=true;return result;
    }
    @Override public void extractBackground(GuiGraphicsExtractor g,int mouseX,int mouseY,float delta) {g.fill(0,0,width,height,preferences.style.background());}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mouseX,int mouseY,float delta) {
        long now=System.nanoTime();camera.update((now-lastUpdate)/1e9,preferences.animate());lastUpdate=now;
        cursorX=mouseX;cursorY=mouseY;
        scheduleFrame(now);
        var style=preferences.style;
        g.fill(0,0,width,34,0xff102431);g.text(font,title,8,6,0xffa0e6d5,false);
        boolean region=camera.mode()==MapCamera.Mode.REGION;
        g.text(font,Component.translatable(region?"gui.realistic_worldgen.map.region_subtitle":"gui.realistic_worldgen.map.globe_subtitle"),8,20,0xff96b1c0,false);
        if(rendered) g.blit(RenderPipelines.GUI_TEXTURED,TEXTURE,mapX,mapY,0,0,mapSize,mapSize,textureSize,textureSize,textureSize,textureSize);
        else g.fill(mapX,mapY,mapX+mapSize,mapY+mapSize,style.unexplored());
        g.outline(mapX-1,mapY-1,mapSize+2,mapSize+2,0xff29414f);
        drawPanel(g);
        overlays(g,mouseX,mouseY);
        super.extractRenderState(g,mouseX,mouseY,delta);
    }
    private void drawPanel(GuiGraphicsExtractor g) {
        int sx=width-146,y=130;
        if(view==null) {
            label(g,ClientPlayNetworking.canSend(AtlasPackets.Request.TYPE)?"Awaiting survey...":"No planet atlas on this server",sx,y,0xffd2dfdf);return;
        }
        label(g,view.shared()?"Shared exploration":"Private exploration",sx,y,0xff9ce2c7);y+=11;
        double percent=view.explored()*25600.0/view.side()/view.side();
        label(g,String.format(Locale.ROOT,"%.4f%% explored",percent),sx,y,0xffc4d1d8);y+=11;
        label(g,view.explored()+" chunks, LOD "+view.level(),sx,y,0xffa3b6c0);y+=11;
        label(g,view.debug()?"Scientific layers: allowed":"Scientific layers: operator only",sx,y,0xff8ca3b2);y+=11;
        if(storms!=null&&System.nanoTime()-lastStormReceived<15_000_000_000L) {
            label(g,"Live cloud field",sx,y,0xffc7d9e2);y+=11;
            g.fill(sx,y+1,sx+7,y+8,0x9095a6ad);label(g,"Low / high deck",sx+10,y,0xffb8c8cf);y+=10;
            g.fill(sx,y+1,sx+7,y+8,0xff779cba);label(g,"Snow phase",sx+10,y,0xffb8c8cf);y+=10;
            g.fill(sx,y+1,sx+7,y+8,0xff8495a5);label(g,"Rain phase",sx+10,y,0xffb8c8cf);y+=11;
        }
        if(minecraft.player!=null) {label(g,String.format(Locale.ROOT,"You: X %d  Z %d",minecraft.player.getBlockX(),minecraft.player.getBlockZ()),sx,y,0xffd8e6ea);y+=11;}
        if(view.spawnKnown()) {label(g,String.format(Locale.ROOT,"Spawn: X %d  Z %d",view.spawnX(),view.spawnZ()),sx,y,0xffffd580);y+=11;}
        if(preferences.legend&&height-y>60) {
            y+=3;
            for(var entry:MapRaster.legend(layer,preferences.style)) {
                if(y>height-44) break;
                g.fill(sx,y+1,sx+7,y+8,entry.color());label(g,entry.label(),sx+10,y,0xffb8c8cf);y+=10;
            }
        }
        for(var line:statusLines) {if(y>height-44) break;label(g,line,sx,y,0xffffb692);y+=10;}
    }
    private void label(GuiGraphicsExtractor g,String text,int x,int y,int color) {
        float scale=(float)preferences.uiScale;
        if(Math.abs(scale-1)<1e-3) {g.text(font,text,x,y,color,false);return;}
        g.pose().pushMatrix();g.pose().translate(x,y);g.pose().scale(scale,scale);g.text(font,text,0,0,color,false);g.pose().popMatrix();
    }
    private void overlays(GuiGraphicsExtractor g,int mouseX,int mouseY) {
        var cam=shownCamera!=null?shownCamera:rasterCamera();double toGui=mapSize/(double)textureSize;
        g.enableScissor(mapX,mapY,mapX+mapSize,mapY+mapSize);
        drawStorms(g,cam,toGui);
        // Compass: north is wherever the ground a little north of the centre projects to.
        double[] c=MapRaster.screen(textureSize,cam,cam.centerX(),cam.centerZ(),cam.sea());
        double[] n=MapRaster.screen(textureSize,cam,cam.centerX(),cam.centerZ()-Math.max(1,cam.span()*.05),cam.sea());
        double angle=Math.atan2(n[1]-c[1],n[0]-c[0]);if(!Double.isFinite(angle)) angle=-Math.PI/2;
        int ox=mapX+mapSize-18,oy=mapY+18;
        g.fill(ox-13,oy-13,ox+14,oy+14,0x90101c24);
        String[] letters={"N","E","S","W"};
        for(int i=0;i<4;i++) {
            double a=angle+i*Math.PI/2;
            for(int r=2;r<8;r++) g.fill(ox+(int)Math.round(Math.cos(a)*r),oy+(int)Math.round(Math.sin(a)*r),ox+(int)Math.round(Math.cos(a)*r)+1,oy+(int)Math.round(Math.sin(a)*r)+1,i==0?0xffff6a5c:0xffb8c8cf);
            g.text(font,letters[i],ox+(int)Math.round(Math.cos(a)*10)-2,oy+(int)Math.round(Math.sin(a)*10)-3,i==0?0xffff6a5c:0xffd8e6ea,false);
        }
        if(preferences.labels) {
            // Scale bar: a round length no longer than a quarter of the view, measured at the view centre.
            double metresPerGui=cam.span()/mapSize,target=cam.span()/4,unit=Math.pow(10,Math.floor(Math.log10(target)));
            double length=unit;for(double m:new double[]{2,5}) if(unit*m<=target) length=unit*m;
            int bar=(int)Math.round(length/metresPerGui),bx=mapX+6,by=mapY+mapSize-8;
            g.fill(bx,by,bx+bar,by+2,0xffe8f0f2);g.fill(bx,by-3,bx+1,by+2,0xffe8f0f2);g.fill(bx+bar-1,by-3,bx+bar,by+2,0xffe8f0f2);
            label(g,(length>=1000?String.format(Locale.ROOT,"%.0f km",length/1000):String.format(Locale.ROOT,"%.0f m",length))+(cam.regional()?"":" at centre"),bx,by-12,0xffe8f0f2);
            label(g,String.format(Locale.ROOT,"Centre X %d Z %d",(int)cam.centerX(),(int)cam.centerZ()),mapX+4,mapY+3,0xffafc5d1);
            // R476. Every name on the map is asked for, not drawn: MapLabels keeps them off each other and off the markers,
            // drops what will not fit rather than piling it up, and haloes what is left so it reads over shaded relief.
            // The player and the spawn come first, then waypoints, then other players.
            var requests=new ArrayList<MapLabels.Request>();
            int radius=(int)Math.round(4*preferences.style.markerScale());
            if(preferences.showPlayer&&minecraft.player!=null)
                request(requests,cam,toGui,minecraft.player.getX(),minecraft.player.getZ(),"You",preferences.style.player(),100,radius+2);
            if(view!=null&&preferences.showSpawn&&view.spawnKnown())
                request(requests,cam,toGui,view.spawnX(),view.spawnZ(),"Spawn",preferences.style.spawn(),90,radius);
            if(preferences.showWaypoints) for(var w:waypoints) {
                if(!w.dimension().equals(dimension())) continue;
                request(requests,cam,toGui,w.x(),w.z(),w.name(),w.color(),50,radius);
            }
            if(view!=null&&preferences.showOthers) for(var other:view.others())
                request(requests,cam,toGui,other.x(),other.z(),other.name(),preferences.style.others(),10,radius);
            MapLabels.draw(new Canvas(g,font),MapLabels.place(requests,new MapLabels.Bounds(mapX,mapY,mapSize,mapSize),font::width));
        }
        g.disableScissor();
        if(place!=null) drawPlaceCard(g);
        if(inside(mouseX,mouseY)) {
            var world=MapRaster.unproject(textureSize,cam,(mouseX-mapX)/toGui,(mouseY-mapY)/toGui);
            if(world!=null) {
                String hover=String.format(Locale.ROOT,"X %d  Z %d",(int)Math.floor(world[0]),(int)Math.floor(world[1]));
                var sample=sampleAt(world[0],world[1]);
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
    /** The storm layer is a live overlay, so a weather update never rebuilds the terrain texture or restarts atlas paging.
     *  Cloud decks and precipitation come from the packet's grid; storms and pressure systems are drawn at positions
     *  extrapolated along their own velocity from the packet's frame, so they keep moving between packets. */
    private void drawStorms(GuiGraphicsExtractor g,MapRaster.Camera cam,double toGui) {
        var sample=storms;
        if(sample==null||!rendered||System.nanoTime()-lastStormReceived>15_000_000_000L)return;
        if(!PlanetMapCloudOverlayPolicy.visible(cam.regional(),cam.centerX(),cam.centerZ(),cam.span(),sample))return;
        int grid=sample.grid();
        double cell=sample.span()/(double)grid;
        int diameter=cam.regional()?Math.clamp((int)Math.ceil(cell/cam.span()*mapSize),1,40)
                :Math.clamp((int)Math.round(mapSize/(double)grid*.72),2,14);
        for(int z=0;z<grid;z++)for(int x=0;x<grid;x++) {
            int low=sample.lowCloud(x,z),high=sample.highCloud(x,z),strength=sample.strength(x,z);
            if(Math.max(Math.max(low,high),strength)<7)continue;
            int phase=sample.phase(x,z);
            double wx=sample.centerX()+(x+.5-grid*.5)*cell;
            double wz=sample.centerZ()+(z+.5-grid*.5)*cell;
            var projected=MapRaster.screen(textureSize,cam,wx,wz,cam.sea()+32);
            if(projected[3]<=0)continue;
            int px=mapX+(int)Math.round(projected[0]*toGui),py=mapY+(int)Math.round(projected[1]*toGui);
            int left=px-diameter/2,top=py-diameter/2;
            if(left>=mapX+mapSize||top>=mapY+mapSize||left+diameter<=mapX||top+diameter<=mapY)continue;
            int deck=AtmosphereMapPackets.deckColour(low,high);if(deck!=0)
                g.fill(left,top,left+diameter,top+diameter,deck);
            if(strength>=7) {
                int alpha=Math.clamp(16+(int)Math.round(Math.sqrt(strength/255.0)*140),0,180);
                int base=phase==AtmosphereMapPackets.SNOW?0x5f819a:phase==AtmosphereMapPackets.RAIN?0x59656e:0x637580;
                g.fill(left,top,left+diameter,top+diameter,(alpha<<24)|base);
            }
            if(strength>110&&diameter>=5)
                g.fill(left+1,top+1,left+Math.max(3,diameter/2),top+Math.max(3,diameter/2),
                    phase==AtmosphereMapPackets.SNOW?0x50d8f0ff:0x50e3edf0);
        }
        double since=(System.nanoTime()-lastStormReceived)/1e9;
        for(int i=0;i<sample.stormCount();i++) {
            var storm=sample.storm(i);
            double wx=PlanetMapCloudOverlayPolicy.drift(storm.x(),storm.vx(),sample.ageTicks(),since);
            double wz=PlanetMapCloudOverlayPolicy.drift(storm.z(),storm.vz(),sample.ageTicks(),since);
            var projected=MapRaster.screen(textureSize,cam,wx,wz,cam.sea()+32);
            if(projected[3]<=0)continue;
            int px=mapX+(int)Math.round(projected[0]*toGui),py=mapY+(int)Math.round(projected[1]*toGui);
            double reach=Math.max(storm.radius(),cell*.5);
            int d=Math.clamp((int)Math.round(reach*2/cam.span()*mapSize),cam.regional()?4:3,cam.regional()?44:12);
            int left=px-d/2,top=py-d/2;
            if(left>=mapX+mapSize||top>=mapY+mapSize||left+d<=mapX||top+d<=mapY)continue;
            boolean snow=(storm.kind()==3);
            int alpha=Math.clamp(60+(int)Math.round(Math.sqrt(storm.strength()/255.0)*150),0,210);
            g.fill(left,top,left+d,top+d,(alpha<<24)|(snow?0x7fa6c2:0x4c5864));
            int core=Math.max(2,d/3);
            g.fill(px-core/2,py-core/2,px-core/2+core,py-core/2+core,storm.flash()>0?0xf0fff2b0:snow?0xd0e6f4ff:0xc0b8c4cc);
        }
        for(int i=0;i<sample.pressureCount();i++) {
            var system=sample.pressure(i);
            double wx=PlanetMapCloudOverlayPolicy.drift(system.x(),system.vx(),sample.ageTicks(),since);
            double wz=PlanetMapCloudOverlayPolicy.drift(system.z(),system.vz(),sample.ageTicks(),since);
            var projected=MapRaster.screen(textureSize,cam,wx,wz,cam.sea()+32);
            if(projected[3]<=0)continue;
            int px=mapX+(int)Math.round(projected[0]*toGui),py=mapY+(int)Math.round(projected[1]*toGui);
            if(px<mapX||py<mapY||px>=mapX+mapSize-6||py>=mapY+mapSize-9)continue;
            g.text(font,system.high()?"H":"L",px,py,system.high()?0xd0e8c872:0xd09cc4ee,false);
        }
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
        if(view==null) return null;int cx=(int)Math.floor(x/16),cz=(int)Math.floor(z/16);int chunks=1<<view.level(),half=(view.side()+31)/32;
        for(var cell:view.points()) {
            var s=cell.sample();
            if(s.chunkX()==cx&&s.chunkZ()==cz) return s;
            if(cell.explored()==(long)chunks*chunks&&Math.floorDiv(s.chunkX()+half,chunks)==Math.floorDiv(cx+half,chunks)&&Math.floorDiv(s.chunkZ()+half,chunks)==Math.floorDiv(cz+half,chunks)) return s;
        }
        return null;
    }
    /** One name, if the point it names is on the visible side of the planet. */
    private void request(java.util.List<MapLabels.Request> out,MapRaster.Camera cam,double toGui,double x,double z,
                         String name,int color,int priority,int radius) {
        if(name==null||name.isBlank()) return;
        double[] p=MapRaster.screen(textureSize,cam,x,z,cam.sea()+8);
        if(p[3]<=0) return;
        out.add(new MapLabels.Request(mapX+p[0]*toGui,mapY+p[1]*toGui,name,color,priority,radius));
    }
    private boolean inside(double x,double y) {return x>=mapX&&x<mapX+mapSize&&y>=mapY&&y<mapY+mapSize;}
    private double[] worldAt(double x,double y) {
        double toTexture=textureSize/(double)mapSize;
        var shown=shownCamera!=null?shownCamera:rasterCamera();
        return MapRaster.unproject(textureSize,shown,(x-mapX)*toTexture,(y-mapY)*toTexture);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean doubleClick) {
        // R476: the description card is above the map. Its close box shuts it; a press anywhere else on it is swallowed
        // rather than starting a drag of the planet underneath.
        if(place!=null&&placeCard!=null&&event.button()==1) {
            if(placeCard.close().contains(event.x(),event.y())) {place=null;placeCard=null;return true;}
            if(placeCard.frame().contains(event.x(),event.y())) return true;
        }
        if(inside(event.x(),event.y())) {
            if(event.button()==1&&doubleClick) {var w=worldAt(event.x(),event.y());if(w!=null) {camera.lookAt(w[0],w[1],preferences.animate());dirty=true;}return true;}
            if(event.button()==1) {dragging=true;setDragging(true);pressX=event.x();pressY=event.y();pressDragged=false;return true;}
            if(event.button()==3) {
                var w=worldAt(event.x(),event.y());
                if(w!=null) {if(event.hasShiftDown()) removeWaypointNear(w[0],w[1]);else addWaypoint(w[0],w[1]);}
                return true;
            }
        }
        return super.mouseClicked(event,doubleClick);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        boolean wasDragging=dragging;dragging=false;
        // A press that did not turn the planet is a question about the place under it.
        if(event.button()==1&&wasDragging&&!pressDragged&&inside(event.x(),event.y())) {describeAt(event.x(),event.y());return true;}
        return super.mouseReleased(event);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy) {
        if(event.button()==1&&(dragging||inside(event.x(),event.y()))) {
            if(Math.hypot(event.x()-pressX,event.y()-pressY)>3) pressDragged=true;
            // The card is anchored to a point on the planet; turning the planet would leave it pointing at nothing.
            if(pressDragged&&place!=null) {place=null;placeCard=null;}
            double toTexture=textureSize/(double)mapSize;
            camera.drag(dx*toTexture,dy*toTexture,textureSize,preferences.sensitivity);dirty=true;return true;
        }
        return super.mouseDragged(event,dx,dy);
    }
    @Override public boolean mouseScrolled(double x,double y,double scrollX,double scrollY) {
        if(inside(x,y)) {
            if(place!=null) {place=null;placeCard=null;}
            // Trackpads deliver two-finger scroll, and on macOS pinch, through this same event; there is no separate pinch input.
            if(scrollY!=0) camera.zoomAt(scrollY,preferences.zoomSensitivity,(x-mapX)/mapSize,(y-mapY)/mapSize,preferences.animate());
            if(scrollX!=0) camera.nudge(-scrollX*.5,0,preferences.sensitivity,preferences.animate());
            dirty=true;return true;
        }
        return super.mouseScrolled(x,y,scrollX,scrollY);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if(event.isEscape()&&place!=null) {place=null;placeCard=null;return true;}
        if(PlanetClient.mapKey.matches(event)) {onClose();return true;}
        boolean animate=preferences.animate();double s=preferences.sensitivity;
        int key=event.key();
        if(key>=InputConstants.KEY_1&&key<=InputConstants.KEY_6) {camera.selectFace(key-InputConstants.KEY_1,animate);dirty=true;return true;}
        switch(key) {
            case InputConstants.KEY_R,InputConstants.KEY_HOME -> recenter();
            case InputConstants.KEY_V -> camera.toggleView(animate);
            case InputConstants.KEY_G -> setView(MapCamera.Mode.GLOBE);
            case InputConstants.KEY_L -> cycleLayer(event.hasShiftDown()?-1:1);
            case InputConstants.KEY_O -> openSettings();
            case InputConstants.KEY_P -> {var w=inside(cursorX,cursorY)?worldAt(cursorX,cursorY):null;if(w!=null) addWaypoint(w[0],w[1]);else addWaypoint(camera.centerX(),camera.centerZ());}
            case InputConstants.KEY_DELETE,InputConstants.KEY_BACKSPACE -> {var w=inside(cursorX,cursorY)?worldAt(cursorX,cursorY):null;if(w!=null) removeWaypointNear(w[0],w[1]);}
            case InputConstants.KEY_EQUALS,InputConstants.KEY_ADD,InputConstants.KEY_PAGEUP -> camera.zoom(1,preferences.zoomSensitivity,animate);
            case InputConstants.KEY_MINUS,org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_KP_MINUS,InputConstants.KEY_PAGEDOWN -> camera.zoom(-1,preferences.zoomSensitivity,animate);
            case InputConstants.KEY_LEFT,InputConstants.KEY_A -> camera.nudge(-1,0,s,animate);
            case InputConstants.KEY_RIGHT,InputConstants.KEY_D -> camera.nudge(1,0,s,animate);
            case InputConstants.KEY_UP,InputConstants.KEY_W -> camera.nudge(0,-1,s,animate);
            case InputConstants.KEY_DOWN,InputConstants.KEY_S -> camera.nudge(0,1,s,animate);
            default -> {return super.keyPressed(event);}
        }
        dirty=true;return true;
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {minecraft.gui.setScreen(parent);}
    /** Called when replaced by another screen too; settings return here, so only a real close releases the texture. */
    @Override public void removed() {
        if(openingSettings) {openingSettings=false;return;}
        closed=true;worker.shutdownNow();if(texture!=null) {minecraft.getTextureManager().release(TEXTURE);texture=null;}
        if(gamepad!=0) {SDLGamepad.SDL_CloseGamepad(gamepad);gamepad=0;}
    }
    @Override public void added() {closed=false;}
}
