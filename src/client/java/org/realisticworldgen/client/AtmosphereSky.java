package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

/**
 * Phase-2 plan P2-6, the Minecraft glue: in atmosphere authority the sky darkness of the live atmosphere drives vanilla's
 * rain and thunder levels (through {@code LocalSkyWeatherMixin}, so vanilla's own sky colour, star dimming and sky light
 * follow), and the visibility, deck and fog layer of the sample at the camera set the fog end ({@code AirSky.apply}).
 * All of it is slewed by {@link AtmosphereSkyMapping.Smoother}. A non-planet level never touches this class's state.
 */
public final class AtmosphereSky {
    private AtmosphereSky() {}

    private static final AtmosphereSkyMapping.Smoother SMOOTHER = new AtmosphereSkyMapping.Smoother();
    private static final WeatherSample SCRATCH = new WeatherSample();
    private static boolean running;

    /** Whether the level is in atmosphere authority (the sky answers from here). */
    public static boolean active(ClientLevel level) {
        return AtmosphereFacade.active(level);
    }

    /** The displayed vanilla rain level for the sky (0 while no frame is held). */
    public static float rainLevel() {return (float) AtmosphereSkyMapping.dryLevel(SMOOTHER.rain(), AirSky.eventDust());}

    /** Whether the planet client answers {@code Level.isRaining()} true: the shown rain or snow at the camera is above 0 (WX-3), never the overcast. */
    public static boolean raining() {return AtmosphereSkyMapping.raining(AtmosphereFacade.skyRain());}

    /** The displayed vanilla thunder level for the sky. */
    public static float thunderLevel() {return (float) AtmosphereSkyMapping.dryLevel(SMOOTHER.thunder(), AirSky.eventDust());}

    /** Once per client level tick, after {@link AtmosphereView#tick}. */
    public static void tick(ClientLevel level) {
        var player = Minecraft.getInstance().player;
        if (player == null || !AtmosphereFacade.active(level)) {
            SMOOTHER.reset();
            running = false;
            return;
        }
        running = true;
        double renderEnd = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0;
        AtmosphereNow now = AtmosphereView.player();
        if (!now.ready()) {
            SMOOTHER.step(AtmosphereSkyMapping.Input.clear(renderEnd));
            return;
        }
        var eye = player.getEyePosition();
        AtmosphereView.sampleAt(eye.x, eye.y, eye.z, 0, SCRATCH);
        var c = now.camera();
        boolean flash = AtmosphereSkyMapping.flashNearby(now.cells(), eye.x, eye.z);
        SMOOTHER.step(new AtmosphereSkyMapping.Input(true, c.skyDarkness(), c.sunOcclusion(), flash, SCRATCH.visibilityBlocks,
                SCRATCH.inCloud, c.fogDensity(), SCRATCH.fogTopY, eye.y, renderEnd));
    }

    /** Called from {@code AirSky.apply} when weather fog is allowed: the fog may only get thicker, never clearer. */
    static void applyFog(FogData fog) {
        if (!running || ClientAtmosphereGuard.disabled()) return;
        double end = SMOOTHER.fogEnd(), render = SMOOTHER.renderEnd();
        if (!(end < render - .5)) return;
        float e = (float) end;
        float by = (float) Math.clamp(1 - end / render, 0, 1);
        fog.environmentalEnd = Math.min(fog.environmentalEnd, e);
        fog.environmentalStart = Math.min(fog.environmentalStart, e * (float) AtmosphereSkyMapping.START_SHARE);
        fog.skyEnd = Math.min(fog.skyEnd, Math.max(fog.environmentalEnd, fog.skyEnd * (1 - by * .5F)));
    }

    /** How deep in a cloud deck the camera is (0 clear, 1 inside), for {@link FogDensity}'s nearest-end floor. */
    static double cloudShare() {return running ? SMOOTHER.cloudShare() : 0;}

    static void forget() {
        SMOOTHER.reset();
        running = false;
    }
}
