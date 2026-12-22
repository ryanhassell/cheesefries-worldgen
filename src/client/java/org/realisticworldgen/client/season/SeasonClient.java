package org.realisticworldgen.client.season;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.season.SeasonClockPackets;
import org.realisticworldgen.fabric.season.SeasonFieldPackets;
import org.realisticworldgen.fabric.season.Seasons;
import org.realisticworldgen.planet.season.FoliageTint;
import org.realisticworldgen.planet.season.LeafPalettes.Species;
import org.realisticworldgen.planet.season.SeasonLocal;

/** Client side of the seasons: the one hub line in {@code PlanetClient} calls {@link #register()}. It installs the clock hook
 *  that {@code Seasons.tick} reads on a client level, receives {@code season_clock_v1}, and drops the clock on disconnect.
 *  Later tasks add their receivers and tints here and in their own files. */
public final class SeasonClient {
    private SeasonClient() {}

    // Keep the initial season packet off the palette-scan path. The client can still be
    // compiling newly arrived terrain, so do at most one frame's worth of rebuilds per tick.
    static final SeasonRemesh REMESH = new SeasonRemesh(SeasonRemeshClient::current, 48);

    /** The Seasonal Leaf Colors option changed: the leaf sections are rebuilt once, a few per frame. */
    static void leafColorsToggled() {
        REMESH.requeueAll();
    }

    /**
     * SN-26: the leaf-fall rate (0..1) of the crown whose leaf block {@code state} stands at {@code pos}, read from the season
     * field at that block ({@link FoliageTint#leafFall(Species, SeasonLocal.Local)}): 0 for a persistent (player) leaf, a leaf the
     * mod does not track, a client with no season window, and any crown that is green, flushing or in the tropics. It is flat 0 with
     * the Seasonal Leaf Colors option off (the default). Reads only; never changes a block.
     */
    public static double leafFallRate(ClientLevel level, BlockPos pos, BlockState state) {
        Species sp = SeasonalFoliageTint.speciesOf(state.getBlock());
        if (sp == null) return 0;
        if (state.hasProperty(LeavesBlock.PERSISTENT) && state.getValue(LeavesBlock.PERSISTENT)) return 0;
        return FoliageTint.leafFall(SeasonalLeafColors.enabled(), sp, SeasonClientField.sample(level.dimension().identifier(), pos));
    }

    /** SN-26: whether any deciduous crown at {@code pos} could be shedding now (the cheap gate before a canopy survey). */
    public static boolean leafFallPossible(ClientLevel level, BlockPos pos) {
        return SeasonalLeafColors.enabled() && FoliageTint.leafFallAny(SeasonClientField.sample(level.dimension().identifier(), pos)) > 0;
    }

    public static void register() {
        Seasons.setClientClock(SeasonClientClock.INSTANCE);
        ClientPlayNetworking.registerGlobalReceiver(SeasonClockPackets.Payload.TYPE, (packet, context) -> {
            var level = context.client().level;
            if (level != null) SeasonClientClock.accept(packet, level.getGameTime());
        });
        ClientPlayNetworking.registerGlobalReceiver(SeasonFieldPackets.Payload.TYPE, (packet, context) -> SeasonClientField.accept(packet));
        // SN-8: the leaf tint (replaces vanilla's foliage and birch sources) and the remesh that follows its keys
        SeasonalFoliageTint.register();
        SeasonalPlantModels.register();   // SN-9: palette D autumn textures, the poplar summer green
        SeasonalGroundTint.register();   // SN-15a: grass straw and the savanna dry season
        SeasonClientField.addListener(REMESH);
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> REMESH.resetResidency());
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) ->
                REMESH.residency(chunk.getPos().x(), chunk.getPos().z(), true));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) ->
                REMESH.residency(chunk.getPos().x(), chunk.getPos().z(), false));
        ClientTickEvents.END_LEVEL_TICK.register(level -> REMESH.tick(REMESH.perFrame()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            SeasonClientClock.forget();
            SeasonClientField.forget();
            REMESH.forget();
        });
    }
}
