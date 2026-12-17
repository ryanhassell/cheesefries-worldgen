package org.realisticworldgen.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.LoadingMap;
import org.realisticworldgen.atlas.LoadingView;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.PlaceDescription;
import org.realisticworldgen.atlas.SpawnPickView;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.planet.PlanetProgress;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** R472. Vanilla's world loading screen, drawn as the planet's while a planet world is being created or loaded in this
 *  game (PlanetLoadingScreenMixin): {@link LoadingView}'s layout through the GUI, and the planet itself, which a thread of
 *  its own draws from the model's fields ({@link LoadingMap}) a few times a second and the render thread uploads.
 *
 *  THE POINTER. The globe turns by dragging, zooms by scrolling, and while the world is asking where to start
 *  ({@link PlanetProgress#choosingSpawn()}) a click picks a spawn. Every hit test is against {@link #shownCamera}, the
 *  camera the picture on screen was actually drawn with, so what is under the pointer is what was clicked -- never a
 *  camera the next frame is going to use. See PlanetLoadingInputMixin for why these events reach the screen at all.
 *
 *  Reads {@link PlanetProgress}; never writes to it except the player's own spawn choice, and to close it when the player
 *  is standing in the world. Nothing here runs on a server thread, so nothing here can slow the planet down. */
public final class PlanetLoadingRenderer {
    private PlanetLoadingRenderer() {}
    private static final Identifier TEXTURE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"planet_loading");
    /** One 256 by 256 texture, a quarter of a mebibyte. */
    private static final int SIZE=256;
    /** The globe turns a full circle every minute and a half, until the player takes hold of it. */
    private static final double TURN=2*Math.PI/90;
    /** Minecraft's MouseButtonInfo values are one-based: InputConstants.MOUSE_BUTTON_LEFT is 1. */
    private static final int LEFT_BUTTON=InputConstants.MOUSE_BUTTON_LEFT;
    /** Pointer travel, in GUI pixels, past which a press is a drag and no longer a click. */
    private static final double DRAG_SLOP=3;
    /** A refused pick says why for this long, then the readout comes back. */
    private static final long MESSAGE_MILLIS=4000;
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"planet-loading-map");t.setDaemon(true);return t;});
    private static PlanetProgress bound;
    private static DynamicTexture texture;
    private static boolean shown;
    private static CompletableFuture<RenderedFrame> frame;
    private static volatile LoadingMap.Prepared prepared;
    private static long lastFrame;
    private static MapRaster.Camera shownCamera;
    private static SpawnPickView.Words words;
    /** The player's own hold on the globe: null until they take it, after which the globe stops turning by itself. */
    private static Double heldYaw;
    private static double heldPitch,zoom=LoadingMap.DEFAULT_ZOOM,focusSpan;
    private static Selection selection;
    private static String message;
    private static long messageAt;
    private static PlanetProgress.Site hovered;
    /** R476. The place last clicked, its card, and where the card is anchored. Open at any stage, not only while a spawn
     *  is being chosen: any place can be asked about. */
    private static PlaceDescription place;
    private static PlaceDescription.Card placeCard;
    private static double placeAnchorX,placeAnchorY;
    private static int placeX,placeZ,placeIndex;
    private static boolean placeCanPick;
    private static boolean pointerDown,pointerDragged,pointerInside;
    private static double pointerX,pointerY,pressX,pressY;
    /** A picked region: where, how wide, and which offered recommendation it is ({@link SpawnPickView#CUSTOM} for the
     *  player's own marker). */
    private record Selection(int x,int z,int radius,int index) {}
    private record RenderedFrame(int[] pixels,MapRaster.Camera camera) {}

    /** Draws the planet's screen in place of vanilla's, if this game is creating a planet world; false if not. */
    public static boolean draw(GuiGraphicsExtractor g,Font font,int width,int height,LevelLoadTracker tracker) {
        var progress=PlanetProgress.current();
        if(progress==null||progress.closed()) return false;
        var minecraft=Minecraft.getInstance();
        if(progress!=bound) {bound=progress;reset();}
        if(texture==null) {
            texture=new DynamicTexture("Realistic Worldgen planet loading map",SIZE,SIZE,true);
            minecraft.getTextureManager().register(TEXTURE,texture);
        }
        schedule(progress);
        // The client's own last stage, from vanilla's tracker, once the spawn is found: before that its fraction is the
        // server's start-up, which the stages above already say better.
        LoadingView.Arrival arrival=null;
        var stages=progress.stages();
        boolean spawned=stages.get(PlanetProgress.Stage.SPAWN.ordinal()).state()==PlanetProgress.State.DONE
                ||stages.get(PlanetProgress.Stage.SPAWN_CHUNKS.ordinal()).state()!=PlanetProgress.State.PENDING;
        if(tracker!=null&&tracker.hasProgress()&&spawned)
            arrival=new LoadingView.Arrival(Component.translatable("gui.realistic_worldgen.loading.arrival").getString(),
                    tracker.isLevelReady()?1:Math.min(.99,tracker.serverProgress()),0);
        LoadingView.draw(new Canvas(g,font,shown),width,height,stages,progress.seconds(),progress.headline(),arrival,
                stage->stageName(stage,progress.spawnStep()),System.currentTimeMillis());
        return true;
    }
    /** The SPAWN stage includes the first real terrain/cave generation around candidate columns. Calling that whole wait
     * "Finding the spawn" made a healthy, expensive cave build look stalled. The server publishes the explicit step and
     * its current construction name; the client changes only the heading and never invents a percentage or an ETA. */
    private static String stageName(PlanetProgress.Stage stage,PlanetProgress.SpawnStep step) {
        if(stage!=PlanetProgress.Stage.SPAWN)return Component.translatable(stage.translationKey()).getString();
        return Component.translatable(step==PlanetProgress.SpawnStep.GENERATING
                ?"gui.realistic_worldgen.loading.stage.spawn_prepare"
                :"gui.realistic_worldgen.loading.stage.spawn_search").getString();
    }
    /** The loading screen closed: the player is in the world. The record of its creation is let go. */
    public static void closed() {
        var progress=PlanetProgress.current();
        if(progress!=null) progress.close();
        bound=null;reset();
        if(texture!=null) {Minecraft.getInstance().getTextureManager().release(TEXTURE);texture=null;}
    }
    private static void reset() {
        frame=null;prepared=null;shown=false;lastFrame=0;shownCamera=null;words=null;heldYaw=null;heldPitch=0;zoom=LoadingMap.DEFAULT_ZOOM;
        focusSpan=0;selection=null;message=null;messageAt=0;hovered=null;pointerDown=false;pointerDragged=false;pointerInside=false;
        closeCard();
    }
    private static void closeCard() {place=null;placeCard=null;placeCanPick=false;placeIndex=SpawnPickView.CUSTOM;}

    // ---------------------------------------------------------------- the picture

    /** A finished picture is uploaded and the next is started. While the pointer is down the globe is redrawn as often as
     *  the map thread can manage it, so a drag turns rather than steps; at rest it is a few frames a second. */
    private static void schedule(PlanetProgress progress) {
        if(frame!=null&&frame.isDone()) {
            try {
                var rendered=frame.join();int[] pixels=rendered.pixels();
                if(pixels!=null&&texture!=null) {
                    var image=texture.getPixels();
                    for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) image.setPixel(x,y,pixels[y*SIZE+x]);
                    texture.upload();shown=true;shownCamera=rendered.camera();
                }
            } catch(CompletionException e) {RealisticWorldgen.LOGGER.warn("Cannot draw the planet on the loading screen",e);}
            frame=null;
        }
        // Model sampling is cached below, so the 256 px preview can turn smoothly without repeating terrain work.
        long now=System.nanoTime(),interval=40_000_000L;
        if(frame==null&&now-lastFrame>interval) {
            var camera=camera(progress);
            var selected=selection;
            frame=CompletableFuture.supplyAsync(()->{
                int cells=LoadingMap.CELLS;long key=LoadingMap.prepareKey(progress,cells);
                var held=prepared;
                if(held==null||held.key()!=key) prepared=held=LoadingMap.prepare(progress,cells);
                return new RenderedFrame(LoadingMap.render(progress,SIZE,camera,cells,
                        selected==null?null:(double)selected.x,selected==null?null:(double)selected.z,held),camera);
            },WORKER);
            lastFrame=now;
        }
    }
    /** The camera the next frame will be drawn with. A picked region is looked at close to; otherwise the whole globe, at
     *  the player's own turn and zoom or, until they take hold of it, turning by itself. */
    private static MapRaster.Camera camera(PlanetProgress progress) {
        var selected=selection;
        double yaw=heldYaw!=null?heldYaw:progress.seconds()*TURN;
        if(selected==null) return LoadingMap.camera(progress,yaw,heldPitch,zoom,null,null,0);
        return LoadingMap.camera(progress,yaw,heldPitch,zoom,(double)selected.x,(double)selected.z,regionSpan(selected));
    }
    private static double regionSpan(Selection selected) {
        return focusSpan>0?focusSpan:selected.radius*3.0;
    }
    /** Ask for a new picture at once. The one on screen is left alone until the new one lands, so turning the globe never
     *  blanks it -- and {@link #shownCamera}, which every hit test uses, always matches what is drawn. */
    private static void redraw() {lastFrame=0;}

    private record Canvas(GuiGraphicsExtractor g,Font font,boolean mapShown) implements LoadingView.Canvas {
        @Override public void fill(int x0,int y0,int x1,int y1,int argb) {g.fill(x0,y0,x1,y1,argb);}
        @Override public void text(String text,int x,int y,int argb) {g.text(font,text,x,y,argb,false);}
        @Override public int width(String text) {return font.width(text);}
        @Override public void map(int x,int y,int size) {
            if(mapShown) g.blit(RenderPipelines.GUI_TEXTURED,TEXTURE,x,y,0,0,size,size,SIZE,SIZE,SIZE,SIZE);
        }
    }
}
