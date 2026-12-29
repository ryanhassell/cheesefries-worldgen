package org.realisticworldgen.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.LoadingMap;
import org.realisticworldgen.atlas.LoadingView;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.PlaceDescription;
import org.realisticworldgen.atlas.SpawnPickView;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.SpawnChoiceService;
import org.realisticworldgen.planet.PlanetProgress;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** R472/R476. Where to start on a new planet, chosen on a real screen once the player is in the world.
 *
 *  WHY HERE AND NOT ON THE LOADING SCREEN. See {@link SpawnChoiceService}: the loading screen is drawn from inside
 *  {@code Minecraft.doWorldLoad}'s busy-wait and cannot be made to take a click in 26.3. This is an ordinary
 *  {@code Screen}, so the pointer, the wheel and the keyboard reach it through the same path they reach every other
 *  screen by, and it gets the client's ordinary frame loop -- which is also what lets the globe be drawn bigger and
 *  turned smoothly.
 *
 *  THE GLOBE. Drawn by the same {@link LoadingMap} the loading screen uses, on a worker thread, into a texture the render
 *  thread uploads. Two things make it smooth where the loading screen's was not. The yaw is a function of REAL ELAPSED
 *  TIME, sampled when a frame is submitted rather than stepped once per frame, so the turn rate does not change with the
 *  frame rate. And a frame is asked for as soon as the last one lands rather than on a fixed 200 ms timer, with the
 *  previous picture left on screen until the new one is ready, so the globe never blanks and never stalls behind a
 *  timer. The texture is {@link #DETAIL} when the globe is still and {@link #TURNING} while it moves, which is what buys
 *  the frame rate to turn at. */
public final class PlanetSpawnScreen extends Screen {
    private static final Identifier TEXTURE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"planet_spawn");
    /** Coarse pixel-art height mesh: 64 terrain cells and 256 pixels while turning, 256 cells (two pixels each) and 512 pixels at rest.
     *  Both share one persistent 1 MiB RGBA texture; the moving raster is expanded with nearest-neighbour pixels,
     *  so beginning or ending a drag never reallocates the texture or blanks the previous picture. */
    public static final int DETAIL=512,TURNING=256;
    public static final int DETAIL_CELLS=256,TURNING_CELLS=64;
    /** A full turn every two minutes, by the clock, until the player takes hold of the globe. */
    private static final double TURN=2*Math.PI/120;
    private static final double DRAG_SLOP=3;

    private final Screen parent;
    private final PlanetProgress progress;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        var t=new Thread(r,"planet-spawn-map");t.setDaemon(true);return t;});
    private PlanetTexture texture;
    private int textureSize;
    private CompletableFuture<Rendered> frame;
    private LoadingMap.Prepared detailPrepared,movingPrepared;
    private boolean shown;
    private MapRaster.Camera shownCamera;
    private LoadingMap.Prepared shownPrepared;
    private final long opened=System.nanoTime();
    private Double heldYaw;
    private double heldPitch,zoom=LoadingMap.DEFAULT_ZOOM,focusSpan;
    private double flatX,flatZ,flatSpan;
    private MapCamera.Mode mode=MapCamera.Mode.GLOBE;
    private Selection selection;
    private PlaceDescription place;
    private PlaceDescription.Card placeCard;
    private double placeAnchorX,placeAnchorY,pointerX,pointerY,pressX,pressY;
    private int placeX,placeZ,placeIndex=SpawnPickView.CUSTOM;
    private boolean placeCanPick,pointerDown,pointerDragged,turning;
    private String message;
    private PlanetProgress.Site hovered;
    private boolean pointerInside;
    // Frames per second while the globe turns, for the record: counted over the last second of drawing.
    private int frames,shownFrames,globeFrames,shownGlobeFrames;
    private long frameWindow=System.nanoTime();
    private record Selection(int x,int z,int radius,int index) {}
    private record Rendered(int[] pixels,int size,MapRaster.Camera camera,LoadingMap.Prepared prepared) {}

    public PlanetSpawnScreen(Screen parent,PlanetProgress progress) {
        super(Component.translatable("gui.realistic_worldgen.spawn.title"));
        this.parent=parent;this.progress=progress;
    }
    /** Whether this planet is still asking the player where to start. */
    public static boolean offered() {return SpawnChoiceService.pending()&&PlanetProgress.current()!=null;}

    @Override protected void init() {
        if(texture==null) {
            textureSize=DETAIL;
            texture=new PlanetTexture(minecraft.getTextureManager(),TEXTURE,"Realistic Worldgen planet spawn map",textureSize,textureSize);
        }
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public boolean shouldCloseOnEsc() {return false;}
    @Override public void removed() {
        worker.shutdownNow();
        if(texture!=null) {texture.close();texture=null;}
    }

    // ---------------------------------------------------------------- the picture

    private SpawnPickView.Rect mapRect() {
        var map=LoadingView.mapLayout(width,height);
        return new SpawnPickView.Rect(map.x(),map.y(),map.size(),map.size());
    }
    private double yaw() {return heldYaw!=null?heldYaw:(System.nanoTime()-opened)/1e9*TURN;}
    private int rasterSize() {return turning||pointerDown?TURNING:DETAIL;}
    private int cells(int size) {return size>=DETAIL?DETAIL_CELLS:TURNING_CELLS;}
    private MapRaster.Camera camera() {
        var selected=selection;
        int cells=cells(rasterSize());
        if(mode==MapCamera.Mode.REGION) {
            Double x=selected==null?flatX:(double)selected.x,z=selected==null?flatZ:(double)selected.z;
            double span=selected==null?(flatSpan>0?flatSpan:progress.side)
                    :(focusSpan>0?focusSpan:selected.radius*3.0);
            return LoadingMap.camera(progress,mode,yaw(),heldPitch,zoom,x,z,span,cells);
        }
        if(selected==null) return LoadingMap.camera(progress,mode,yaw(),heldPitch,zoom,null,null,0,cells);
        return LoadingMap.camera(progress,mode,yaw(),heldPitch,zoom,(double)selected.x,(double)selected.z,
                focusSpan>0?focusSpan:selected.radius*3.0,cells);
    }
    /** Uploads whatever has finished and asks for the next at once. Nothing is on a timer: the globe turns as fast as the
     *  worker can draw it, and the picture already on screen is kept until the next one lands. */
    private void schedule() {
        if(frame!=null&&frame.isDone()) {
            try {
                var rendered=frame.join();
                if(rendered.pixels()!=null&&texture!=null) {
                    var image=texture.getPixels();
                    // Moving frames are deliberately cheaper, then expanded into the one persistent detailed texture.
                    // Keeping that texture avoids a blank flash and GPU allocation on every press/release.
                    for(int y=0;y<textureSize;y++) for(int x=0;x<textureSize;x++) {
                        int sx=x*rendered.size()/textureSize,sy=y*rendered.size()/textureSize;
                        image.setPixel(x,y,rendered.pixels()[sy*rendered.size()+sx]);
                    }
                    texture.upload();shown=true;shownCamera=rendered.camera();shownPrepared=rendered.prepared();globeFrames++;
                }
            } catch(CompletionException e) {RealisticWorldgen.LOGGER.warn("Cannot draw the planet on the spawn screen",e);}
            frame=null;
        }
        if(frame==null) {
            int size=rasterSize();var camera=camera();var selected=selection;
            int cells=cells(size);
            frame=CompletableFuture.supplyAsync(()->{
                var prepared=prepared(cells);
                return new Rendered(LoadingMap.render(progress,size,camera,cells,
                        selected==null?null:(double)selected.x,selected==null?null:(double)selected.z,prepared),size,camera,prepared);
            },worker);
        }
        turning=mode==MapCamera.Mode.GLOBE&&heldYaw==null;
    }
    /** Model sampling changes only as creation advances, not when the camera turns. Keep one bounded sample per detail tier. */
    private LoadingMap.Prepared prepared(int cells) {
        var held=cells>=DETAIL_CELLS?detailPrepared:movingPrepared;
        long key=LoadingMap.prepareKey(progress,cells);
        if(held==null||held.key()!=key) {
            held=LoadingMap.prepare(progress,cells);
            if(cells>=DETAIL_CELLS) detailPrepared=held;else movingPrepared=held;
        }
        return held;
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        g.fill(0,0,width,height,0xff0d1b24);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        if(!offered()||SpawnChoiceService.progress()!=progress) {onClose();return;}
        schedule();
        frames++;
        long now=System.nanoTime();
        if(now-frameWindow>=1_000_000_000L) {
            shownFrames=frames;frames=0;shownGlobeFrames=globeFrames;globeFrames=0;frameWindow=now;
        }
        var canvas=new Canvas(g,font,shown);
        var map=mapRect();
        // The planet, and the frame round it.
        g.fill(map.x()-1,map.y()-1,map.x()+map.width()+1,map.y()+map.height()+1,0xff29414f);
        g.fill(map.x(),map.y(),map.x()+map.width(),map.y()+map.height(),0xff101f28);
        if(shown) g.blit(GuiPipeline.TEXTURED,TEXTURE,map.x(),map.y(),0,0,map.width(),map.height(),
                textureSize,textureSize,textureSize,textureSize);
        drawViewControls(g,map);
        // One header line, above both columns and clipped to the window: the panel carries the title itself, and the
        // map's own top edge is only eight pixels below this.
        String subtitle=Component.translatable("gui.realistic_worldgen.spawn.subtitle").getString();
        g.text(font,font.plainSubstrByWidth(subtitle,width-16),8,6,0xff96b1c0,false);
        var words=words();
        var recommendations=progress.spawnRecommendations();
        var layout=SpawnPickView.layout(width,height,recommendations,selection!=null);
        var camera=shownCamera;
        var highlight=selection==null||camera==null||!camera.regional()?null
                :SpawnPickView.region(map,textureSize,camera,selection.x,selection.z,progress.sea+8,selection.radius);
        var labels=camera==null?List.<SpawnPickView.Label>of():SpawnPickView.labels(map,textureSize,camera,recommendations);
        var pick=selection==null?null:new SpawnPickView.Pick(selection.x,selection.z,selection.radius,selection.index);
        var hover=hovered==null||!pointerInside?null
                :SpawnPickView.readout(hovered,tr(hovered.ground().translationKey()),words);
        String note=message!=null?message:progress.spawnChoiceMessage();
        SpawnPickView.draw(canvas,layout,words,new SpawnPickView.State(recommendations,pick,hover,note,false,
                highlight,labels,progress.sea));
        if(place!=null) {
            String action=placeCanPick?words.confirm():null;
            placeCard=PlaceDescription.card(canvas,place,map,placeAnchorX,placeAnchorY,action);
            PlaceDescription.draw(canvas,placeCard,place,action);
        }
        super.extractRenderState(g);
    }
    /** Frames drawn in the last whole second, for the smoothness measurement. */
    public int framesPerSecond() {return shownFrames;}
    /** New pictures of the PLANET in the last whole second. This is the number that decides whether a turn looks
     *  smooth: the screen can run at any rate, but the globe only moves when a raster lands. */
    public int globeFramesPerSecond() {return shownGlobeFrames;}

    /** Two explicit, responsive view controls laid over the map rather than buried in the spawn-choice panel. */
    private SpawnPickView.Rect[] viewControls(SpawnPickView.Rect map) {
        int width=Math.min(72,Math.max(52,(map.width()-22)/2));
        return new SpawnPickView.Rect[]{new SpawnPickView.Rect(map.x()+8,map.y()+8,width,18),
                new SpawnPickView.Rect(map.x()+12+width,map.y()+8,width,18)};
    }
    private void drawViewControls(GuiGraphicsExtractor g,SpawnPickView.Rect map) {
        var controls=viewControls(map);String[] labels={tr("gui.realistic_worldgen.map.globe"),tr("gui.realistic_worldgen.map.flat")};
        for(int i=0;i<controls.length;i++) {
            var at=controls[i];boolean selected=(i==0)==(mode==MapCamera.Mode.GLOBE);
            g.fill(at.x(),at.y(),at.x()+at.width(),at.y()+at.height(),selected?0xe0356574:0xc0102029);
            g.outline(at.x(),at.y(),at.width(),at.height(),selected?0xff8de0d0:0xff405866);
            int tx=at.x()+(at.width()-font.width(labels[i]))/2;
            g.text(font,labels[i],tx,at.y()+5,selected?0xffecffff:0xffa8bcc5,false);
        }
    }
    private void setView(MapCamera.Mode next) {
        if(mode==next) return;
        mode=next;place=null;placeCard=null;hovered=null;
        // A flat view is north-up and does not auto-turn. Returning to the globe keeps its last orientation.
        if(next==MapCamera.Mode.REGION) {
            heldYaw=yaw();
            if(shownCamera!=null) {flatX=shownCamera.centerX();flatZ=shownCamera.centerZ();}
            if(flatSpan<=0) flatSpan=progress.side;
        }
        turning=true;
    }

    // ---------------------------------------------------------------- the pointer

    @Override public boolean mouseClicked(MouseButtonEvent event,boolean doubleClick) {
        if(event.button()!=InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event,doubleClick);
        double x=event.x(),y=event.y();
        if(place!=null&&placeCard!=null) {
            if(placeCard.close().contains(x,y)) {place=null;placeCard=null;return true;}
            if(placeCanPick&&placeCard.action().valid()&&placeCard.action().contains(x,y)) {confirm();return true;}
            if(placeCard.frame().contains(x,y)) return true;
        }
        var viewControls=viewControls(mapRect());
        if(viewControls[0].contains(x,y)) {setView(MapCamera.Mode.GLOBE);return true;}
        if(viewControls[1].contains(x,y)) {setView(MapCamera.Mode.REGION);return true;}
        if(handleControl(x,y)) return true;
        if(!mapRect().contains(x,y)) return super.mouseClicked(event,doubleClick);
        pointerDown=true;pointerDragged=false;pointerX=pressX=x;pointerY=pressY=y;
        return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if(event.button()!=InputConstants.MOUSE_BUTTON_LEFT||!pointerDown) return super.mouseReleased(event);
        pointerDown=false;
        boolean dragged=pointerDragged;pointerDragged=false;
        if(!dragged) describeAt(event.x(),event.y());
        return true;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy) {
        if(!pointerDown) return super.mouseDragged(event,dx,dy);
        pointerX=event.x();pointerY=event.y();
        if(Math.hypot(event.x()-pressX,event.y()-pressY)>DRAG_SLOP) pointerDragged=true;
        if(pointerDragged) {
            if(place!=null) {place=null;placeCard=null;}
            if(selection==null&&(dx!=0||dy!=0)) {
                if(mode==MapCamera.Mode.GLOBE) {
                    heldYaw=yaw()+dx*.012;
                    heldPitch=Math.IEEEremainder(heldPitch-dy*.010,2*Math.PI);
                } else {
                    double span=flatSpan>0?flatSpan:progress.side;
                    flatX=fold(flatX-dx/mapRect().width()*span);
                    flatZ=fold(flatZ-dy/mapRect().height()*span);
                }
            }
        }
        return true;
    }
    @Override public void mouseMoved(double mouseX,double mouseY) {
        pointerX=mouseX;pointerY=mouseY;
        pointerInside=mapRect().contains(mouseX,mouseY);
        hovered=pointerInside?siteUnder(mouseX,mouseY):null;
    }
    @Override public boolean mouseScrolled(double mouseX,double mouseY,double scrollX,double scrollY) {
        if(scrollY==0||!mapRect().contains(mouseX,mouseY)) return super.mouseScrolled(mouseX,mouseY,scrollX,scrollY);
        double step=Math.pow(1.18,scrollY);
        if(selection==null&&mode==MapCamera.Mode.GLOBE) {
            heldYaw=yaw();zoom=Math.clamp(zoom*step,LoadingMap.MIN_ZOOM,LoadingMap.MAX_ZOOM);
        } else if(selection==null) {
            flatSpan=Math.clamp((flatSpan>0?flatSpan:progress.side)/step,64,progress.side);
        }
        else focusSpan=Math.clamp((focusSpan>0?focusSpan:selection.radius*3.0)/step,selection.radius*.6,selection.radius*12.0);
        if(place!=null) {place=null;placeCard=null;}
        hovered=siteUnder(mouseX,mouseY);
        return true;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if(event.isEscape()) {
            if(place!=null) {place=null;placeCard=null;return true;}
            if(selection!=null) {selection=null;focusSpan=0;return true;}
            keep();return true;
        }
        int key=event.key();
        if((key==InputConstants.KEY_RETURN||key==InputConstants.KEY_NUMPADENTER)&&selection!=null) {confirm();return true;}
        if(key==InputConstants.KEY_G) {setView(MapCamera.Mode.GLOBE);return true;}
        if(key==InputConstants.KEY_V) {setView(mode==MapCamera.Mode.GLOBE?MapCamera.Mode.REGION:MapCamera.Mode.GLOBE);return true;}
        if(key==InputConstants.KEY_R) {keep();return true;}
        return super.keyPressed(event);
    }

    private boolean handleControl(double x,double y) {
        var recommendations=progress.spawnRecommendations();
        var layout=SpawnPickView.layout(width,height,recommendations,selection!=null);
        for(int i=0;i<layout.cards().size()&&i<recommendations.size();i++) if(layout.cards().get(i).contains(x,y)) {
            var recommendation=recommendations.get(i);
            selection=new Selection(recommendation.x(),recommendation.z(),progress.spawnChoiceRadius(),i);
            focusSpan=0;place=null;placeCard=null;message=null;return true;
        }
        if(layout.automatic().contains(x,y)) {keep();return true;}
        if(layout.confirm().valid()&&layout.confirm().contains(x,y)) {confirm();return true;}
        if(layout.clear().valid()&&layout.clear().contains(x,y)) {selection=null;focusSpan=0;message=null;return true;}
        return layout.panel().contains(x,y);
    }
    private double fold(double value) {
        double half=progress.side/2.0;
        if(progress.topology==org.realisticworldgen.planet.PlanetConfig.Topology.WRAPPED)
            return value-progress.side*Math.floor((value+half)/progress.side);
        return Math.clamp(value,-half,half);
    }
    /** The player keeps the spawn the game found, and goes back to their world. */
    private void keep() {
        SpawnChoiceService.keep(progress);
        if(SpawnChoiceService.progress()!=progress) onClose();
    }
    /** The player takes the region they picked. The server searches it and moves them; a refusal comes back as words. */
    private void confirm() {
        var selected=selection;
        if(selected==null) return;
        place=null;placeCard=null;message=null;
        SpawnChoiceService.choose(progress,selected.x,selected.z,reply->minecraft.execute(()->{
            if(minecraft.gui.screen()!=this) return;
            // Progress already carries the refusal. An old reply must not overwrite the next search.
            if(reply==null) onClose();
        }));
    }
    @Override public void onClose() {minecraft.gui.setScreen(parent);}

    private PlanetProgress.Site siteUnder(double mouseX,double mouseY) {
        var camera=shownCamera;
        if(camera==null) return null;
        double[] world=SpawnPickView.world(mapRect(),textureSize,camera,mouseX,mouseY,shownPrepared);
        return world==null?null:progress.site(world[0],world[1]);
    }
    private void describeAt(double mouseX,double mouseY) {
        var map=mapRect();var camera=shownCamera;
        if(!map.contains(mouseX,mouseY)||camera==null) return;
        var words=words();
        var recommendations=progress.spawnRecommendations();
        int nearest=-1;double nearestDistance=64;
        for(var label:SpawnPickView.labels(map,textureSize,camera,recommendations)) {
            double distance=Math.pow(label.x()-mouseX,2)+Math.pow(label.y()-mouseY,2);
            if(distance<nearestDistance) {nearestDistance=distance;nearest=label.number()-1;}
        }
        double[] world=nearest>=0
                ?new double[]{recommendations.get(nearest).x(),recommendations.get(nearest).z()}
                :SpawnPickView.world(map,textureSize,camera,mouseX,mouseY,shownPrepared);
        if(world==null) {place=null;message=SpawnPickView.refusal(PlanetProgress.Refusal.OFF_PLANET,words);return;}
        var site=progress.site(world[0],world[1]);
        if(site==null) {place=null;message=SpawnPickView.refusal(PlanetProgress.Refusal.NOT_READY,words);return;}
        var grid=progress.grid;
        var description=PlaceDescription.of(site,tr(site.ground().translationKey()),
                grid==null?0:Math.max(1,progress.side/grid.n));
        if(nearest>=0) {
            var recommendation=recommendations.get(nearest);
            description=description.withTitle(recommendation.title())
                    .with(new PlaceDescription.Row("Start",recommendation.difficulty().label+" -- "+recommendation.description(),
                            SpawnPickView.difficultyColor(recommendation.difficulty())));
        }
        int x=(int)Math.round(world[0]/16)*16,z=(int)Math.round(world[1]/16)*16;
        var refusal=progress.canSpawnAt(x,z);
        if(refusal!=PlanetProgress.Refusal.NONE)
            description=description.with(new PlaceDescription.Row("Start",SpawnPickView.refusal(refusal,words),0xffef806f));
        place=description;placeCard=null;placeAnchorX=mouseX;placeAnchorY=mouseY;
        placeX=x;placeZ=z;placeIndex=nearest>=0?nearest:SpawnPickView.CUSTOM;
        placeCanPick=refusal==PlanetProgress.Refusal.NONE;
        message=null;
        if(placeCanPick) selectionPreview();
    }
    /** Picking from the card sets the region the confirm button will use. */
    private void selectionPreview() {
        selection=new Selection(placeX,placeZ,progress.spawnChoiceRadius(),placeIndex);
        focusSpan=0;
    }

    private SpawnPickView.Words words;
    private SpawnPickView.Words words() {
        if(words==null) words=new SpawnPickView.Words(
                tr("gui.realistic_worldgen.spawn.title"),tr("gui.realistic_worldgen.spawn.hint"),
                tr("gui.realistic_worldgen.spawn.controls"),tr("gui.realistic_worldgen.loading.spawn.custom"),
                tr("gui.realistic_worldgen.loading.spawn.custom_detail"),tr("gui.realistic_worldgen.loading.spawn.here"),
                tr("gui.realistic_worldgen.loading.spawn.clear"),tr("gui.realistic_worldgen.spawn.keep"),
                tr("gui.realistic_worldgen.loading.spawn.pick"),tr("gui.realistic_worldgen.loading.spawn.land"),
                tr("gui.realistic_worldgen.loading.spawn.sea"),tr("gui.realistic_worldgen.loading.spawn.above_sea"),
                tr("gui.realistic_worldgen.loading.spawn.deep"),tr("gui.realistic_worldgen.loading.spawn.outside"),
                tr("gui.realistic_worldgen.loading.spawn.ocean"),tr("gui.realistic_worldgen.loading.spawn.off_planet"),
                tr("gui.realistic_worldgen.loading.spawn.not_ready"),tr("gui.realistic_worldgen.loading.spawn.waiting"));
        return words;
    }
    private static String tr(String key) {return Component.translatable(key).getString();}
    private record Canvas(GuiGraphicsExtractor g,net.minecraft.client.gui.Font font,boolean mapShown) implements LoadingView.Canvas {
        @Override public void fill(int x0,int y0,int x1,int y1,int argb) {g.fill(x0,y0,x1,y1,argb);}
        @Override public void text(String text,int x,int y,int argb) {g.text(font,text,x,y,argb,false);}
        @Override public int width(String text) {return font.width(text);}
        @Override public void map(int x,int y,int size) {}
    }
    /** Lets the globe turn by itself again, for the smoothness measurement. */
    public void releaseGlobe() {heldYaw=null;selection=null;focusSpan=0;}
    /** Stops it, so the detailed raster is the one on screen. */
    public void holdGlobe() {heldYaw=yaw();}
    /** For the game test: the screen's own state, without reaching into its fields. */
    public boolean hasCard() {return place!=null;}
    public boolean hasSelection() {return selection!=null;}
    public double globeYaw() {return yaw();}
    public int textureSize() {return textureSize;}
}
