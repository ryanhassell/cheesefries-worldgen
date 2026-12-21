package org.realisticworldgen.client;

import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

/**
 * Preserve the storm front's climate sample for fog and audio. WindGroundDebris
 * and WindAir already lift the local material. No distant sheets or billboards
 * are needed, especially over water or terrain the client has yet to load.
 */
public final class DustWallRenderer {
    private static final WeatherSample WEATHER=new WeatherSample();
    private static ClientLevel level;
    private static long sampledAt=Long.MIN_VALUE;
    private static boolean tracking;
    private static double exposure=1;
    private DustWallRenderer() {}

    static String debugLine() {return tracking?"dust front, ground grains only":"no wall";}

    public static void submit(LevelRenderState render,SubmitNodeCollector out) {
        DustWallGuard.runWall("DustWallRenderer.submit",()->sampleExposure(render));
    }

    private static void sampleExposure(LevelRenderState render) {
        var world=Minecraft.getInstance().level;
        if(world==null) {
            level=null;
            tracking=false;
            SandLook.exposure(1);
            return;
        }
        long now=world.getGameTime();
        boolean front=SandLook.wall()!=null;
        if(level!=world||sampledAt!=now||tracking!=front) {
            var event=LocalWeatherView.events(world);
            var camera=render.cameraRenderState.pos;
            exposure=front||SandstormFogPolicy.strength(event)>0
                    ?DustWallClimate.at(world,camera.x(),camera.y(),camera.z(),event,WEATHER):1;
            level=world;
            sampledAt=now;
            tracking=front;
        }
        SandLook.exposure(exposure);
    }

    // Existing cloud integrations call these from inside an open GPU pass.
    // Keep both entry points compatible without touching that pass.
    public static void drawAfterClouds(RenderPass pass) {}
    public static void drawAfterCloudsGuarded(RenderPass pass) {}
}
