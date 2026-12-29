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
import org.realisticworldgen.fabric.RainPuddlePolicy;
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
        AtmosphereNow now = AtmosphereView.player();
        // A loaded leaf may precede its weather window. Do not borrow the previous window's edge.
        if (!CameraRain.covered(now, pos.getX() + .5, pos.getZ() + .5) || !exposed(level, pos)) {
            return Biome.Precipitation.NONE;
        }
        if (!Minecraft.getInstance().isSameThread()) {
            // Mirror the server's column without loading a chunk or priming a heightmap on a worker.
            int x = ClientRainColumns.centre(pos.getX()), z = ClientRainColumns.centre(pos.getZ());
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            var type = Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
            double ground = chunk != null && chunk.hasPrimedHeightmap(type)
                    ? Heights.free(chunk, type, pos.getX(), pos.getZ()) : Double.NaN;
            return backgroundPhase(now, x, z, pos.getY(), ground);
        }
        return COLUMNS.phase(now.sourceId(), now.generation(), level.getGameTime(), pos, ground(level, pos), READER);
    }

    // Workers use the published frames only. A query high above the site still sees the phase at the ground.
    static Biome.Precipitation backgroundPhase(AtmosphereNow now, int x, int z, int queryY, double ground) {
        double y = Double.isNaN(ground) ? queryY : ground + 1;
        WeatherSample s = WeatherSampler.sample(now.frameA(), now.frameB(), x, y, z, ground, now.weatherTick(), null);
        return AtmosphereWeatherAdapter.phase(AtmosphereWeatherAdapter.columnOf(s,
                now.introRamp() * now.staleFactor()));
    }

    /** Client tick only, at the first open block of a loaded site. A camera shower alone cannot cause an impact. */
    static boolean rainImpact(Air.State state, BlockPos pos, boolean pool) {
        return state.localWeather ? rainImpact(state.level, pos, pool) : state.level.isRainingAt(pos);
    }

    static boolean rainImpact(ClientLevel level, BlockPos pos, boolean pool) {
        return AtmosphereView.rainVisible(level) && exposed(level, pos)
                && impactAt(level.getGameTime(), pos, pool, ground(level, pos));
    }

    static boolean impactAt(long game, BlockPos pos, boolean pool, int ground) {
        if (!COLUMNS.impact(AtmosphereView.player(), game, pos, pool, ground, READER)) return false;
        if (!pool) return true;
        // A cached rainy chunk can outlast the downpour at a hollow. RainPuddleService
        // checks the actual block centre, so confirm only these runoff splashes there.
        var site = AtmosphereView.sampleAt(pos.getX() + .5, ground + 1, pos.getZ() + .5, ground, 0, SCRATCH);
        return RainPuddlePolicy.forms(site.rainIntensity, site.snowIntensity, true, true, true);
    }

    // Only a selected landing, once per spot. The survey's cached column can stay wet
    // as the storm edge passes. The spot is at the first free no-leaves height.
    static boolean liquidLanding(BlockPos pos) {
        var site = AtmosphereView.sampleAt(pos.getX() + .5, pos.getY() + 1, pos.getZ() + .5, pos.getY(), 0, SCRATCH);
        return site.rainIntensity > AtmosphereWeatherAdapter.PHASE_MIN && site.rainIntensity >= site.snowIntensity;
    }

    private static boolean exposed(ClientLevel level, BlockPos pos) {
        return level.canHaveWeather() && PrecipitationPass.loadedColumn(level, pos.getX(), pos.getZ())
                && level.canSeeSky(pos)
                && Heights.free(level, Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) <= pos.getY();
    }

    private static int ground(ClientLevel level, BlockPos pos) {
        return Heights.free(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ());
    }

    private static final ClientRainColumns.Reader READER = (x, z, ground) ->
            AtmosphereView.sampleAt(x, ground + 1, z, ground, 0, SCRATCH);

    // A failed session skips all future sky ticks. Its cached storm must stop lighting the sky immediately.
    /** The displayed vanilla rain level for the sky, eased during ordinary gaps in coverage. */
    public static float rainLevel() {
        return ClientAtmosphereGuard.disabled() ? 0 : (float) AtmosphereSkyMapping.dryLevel(SMOOTHER.rain(), AirSky.eventDust());
    }

    /** Whether the planet client answers {@code Level.isRaining()} true: the shown rain or snow at the camera is above 0 (WX-3), never the overcast. */
    public static boolean raining() {return AtmosphereSkyMapping.raining(AtmosphereFacade.skyRain(AtmosphereView.localSky()));}

    /** The displayed vanilla thunder level for the sky. */
    public static float thunderLevel() {
        return ClientAtmosphereGuard.disabled() ? 0 : (float) AtmosphereSkyMapping.dryLevel(SMOOTHER.thunder(), AirSky.eventDust());
    }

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
        AtmosphereNow now = AtmosphereView.localSky();
        if (!now.ready()) {
            SMOOTHER.step(AtmosphereSkyMapping.Input.clear(renderEnd));
            return;
        }
        var eye = player.getEyePosition();
        // Use the same local clearance as the camera probe. The regional
        // mean can put a dry ridge inside a deck that is overhead.
        double ground = AtmosphereView.groundAt(level, eye.x, eye.z);
        AtmosphereView.sampleAt(eye.x, eye.y, eye.z, ground, 0, SCRATCH);
        var c = now.camera();
        boolean flash = AtmosphereSkyMapping.flashNearby(now.cells(), eye.x, eye.z,
                now.frameB() != null ? now.frameB() : now.frameA());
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
    static void applyFog(FogData fog, double bank, double mist) {
        if (ClientAtmosphereGuard.disabled()) return;
        // The option can change between ticks. Compare held distances with their own frame's range.
        double range = running ? SMOOTHER.renderEnd() : Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0;
        WeatherVisuals.current().mist(fog, bank, mist, running ? SMOOTHER.cloudShare() : 0,
                running ? SMOOTHER.fogEnd() : range, range);
    }

    /** How deep in a cloud deck the camera is (0 clear, 1 inside), for {@link FogDensity}'s nearest-end floor. */
    static double cloudShare() {return running && !ClientAtmosphereGuard.disabled() ? SMOOTHER.cloudShare() : 0;}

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
