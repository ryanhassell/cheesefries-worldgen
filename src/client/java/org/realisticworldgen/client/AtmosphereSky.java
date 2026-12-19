package org.realisticworldgen.client;

import org.realisticworldgen.fabric.Heights;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.LowDeck;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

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
    private static final ClientRainColumns COLUMNS = new ClientRainColumns();
    private static boolean running;

    /** Whether the level is in atmosphere authority (the sky answers from here). */
    public static boolean active(ClientLevel level) {
        return AtmosphereFacade.active(level);
    }

    /** Exposure belongs to the individual block, even for two neighbours in the same weather column. */
    public static Biome.Precipitation precipitationAt(ClientLevel level, BlockPos pos) {
        if (!AtmosphereView.ready() || !level.canHaveWeather() || !level.canSeeSky(pos)
                || Heights.free(level,Heightmap.Types.MOTION_BLOCKING,pos.getX(),pos.getZ()) > pos.getY()) {
            return Biome.Precipitation.NONE;
        }
        AtmosphereNow now = AtmosphereView.player();
        if (!Minecraft.getInstance().isSameThread()) {
            // Background readers may only see the published frame pair, never the mutable timeline or cache.
            int x = ClientRainColumns.centre(pos.getX()), z = ClientRainColumns.centre(pos.getZ());
            WeatherSample s = WeatherSampler.sample(now.frameA(), now.frameB(), x, pos.getY(), z, Double.NaN,
                    now.weatherTick(), null);
            return AtmosphereWeatherAdapter.phase(AtmosphereWeatherAdapter.columnOf(s,
                    now.introRamp() * now.staleFactor()));
        }
        return COLUMNS.phase(now.sourceId(), now.generation(), level.getGameTime(), pos, (x, z) -> {
            int ground = Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            return AtmosphereView.sampleAt(x, ground + 1, z, ground, 0, SCRATCH);
        });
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
        var deck = CloudStyleRouter.lowDeck(LowDeck.merged(SCRATCH.cloudMid, SCRATCH.midBaseY, SCRATCH.lowBaseY));
        var frame = CloudStyleRouter.frameValues();
        int tint = 0;
        if (Double.isFinite(deck.baseY()) && frame != null) {
            double[] bottom = frame.lit(deck.lightWord(), 0, 1, 0);
            tint = CloudPalette.tint(bottom[0], bottom[1], bottom[2], CloudStyleRouter.lastCloudColor());
        }
        SMOOTHER.step(new AtmosphereSkyMapping.Input(true, c.skyDarkness(), c.sunOcclusion(), flash, SCRATCH.visibilityBlocks,
                SCRATCH.inCloud, c.fogDensity(), SCRATCH.fogTopY, eye.y, renderEnd),
                frame == null ? Double.NaN : deck.baseY(), SCRATCH.cloudLow, tint);
    }

    /** Called from {@code AirSky.apply} when weather fog is allowed: the fog may only get thicker, never clearer. */
    static void applyFog(FogData fog) {
        if (!running || ClientAtmosphereGuard.disabled()) return;
        if (SMOOTHER.underWeight() > 0) {
            fog.color.set(SMOOTHER.tint(fog.color.x(), 0), SMOOTHER.tint(fog.color.y(), 1),
                    SMOOTHER.tint(fog.color.z(), 2), fog.color.w());
        }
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

    /** The same eased weight as terrain fog, with the player's fog setting applied once. */
    public static double underDeckHaze() {
        if (!running || ClientAtmosphereGuard.disabled()) return 0;
        return Math.min(1, SMOOTHER.underWeight() * FogDensityOption.density());
    }

    static void forget() {
        COLUMNS.clear();
        SMOOTHER.reset();
        running = false;
    }
}
