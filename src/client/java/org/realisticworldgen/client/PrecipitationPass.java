package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;

/**
 * One instance per weather renderer or splash tick owner. Both vanilla loops read intensity before visiting
 * any columns. At that point take one camera sample and keep its ceiling and phase for the rest of this pass.
 * Only the tick pass checks the landing site too. Do not sample the atmosphere per rendered streak.
 * A null phase delegates to vanilla. A dry planet has its own NONE even when the crash guard is tripped.
 */
public final class PrecipitationPass {
    interface Reads {
        boolean impact(ClientLevel level, BlockPos pos);
        default float rain(ClientLevel level, float partial) { return level.getRainLevel(partial); }
        default Biome.Precipitation biome(ClientLevel level, BlockPos pos) { return level.getPrecipitationAt(pos); }
        default boolean loaded(ClientLevel level, BlockPos pos) {
            return loadedColumn(level, pos.getX(), pos.getZ());
        }
        default AtmospherePrecipitation.Forms forms(ClientLevel level) { return AtmospherePrecipitation.live(level); }
    }

    private static final Reads LIVE = (level, pos) -> AtmosphereSky.rainImpact(level, pos, false);
    private final Reads reads;
    private Biome.Precipitation phase;
    private boolean impacts;
    private double ceiling = Double.NaN;

    public PrecipitationPass() { this(LIVE); }
    PrecipitationPass(Reads reads) { this.reads = reads; }

    /** ClientLevel.hasChunk always succeeds in 26.4.1. Check the client cache before reading a surface or emitting precipitation. */
    static boolean loadedColumn(ClientLevel level, int x, int z) {
        return level.getChunkSource().hasChunk(x >> 4, z >> 4);
    }

    public float columns(ClientLevel level, float partial) { return begin(level, partial, false); }
    public float splashes(ClientLevel level, float partial) { return begin(level, partial, true); }

    private float begin(ClientLevel level, float partial, boolean splashes) {
        ceiling = Double.NaN;
        phase = null;
        impacts = splashes;
        if (!AtmosphereFacade.active(level)) return reads.rain(level, partial);
        if (!AtmosphereFacade.ready()) {
            phase = Biome.Precipitation.NONE;
            return 0;
        }
        var forms = reads.forms(level);
        // Resolving forms may trip the guard. Read the phase and intensity together after that boundary.
        var now = AtmosphereFacade.now();
        if (forms != null) ceiling = forms.ceilingY();
        if (!AtmosphereView.rainVisible(level)) {
            phase = Biome.Precipitation.NONE;
            return 0;
        }
        float rain = AtmosphereFacade.rain(now);
        if (splashes) {
            phase = AtmosphereFacade.precipitation(now);
            return (float) AtmospherePrecipitation.splashLevel(forms, rain);
        }
        // These columns draw only the liquid part of a mixture. LocalSnow owns the flakes.
        // Moving a snow instance to the rain list later keeps its snow drift and brighter light.
        float intensity = (float) AtmospherePrecipitation.columnLevel(forms, rain);
        phase = intensity > 0 ? Biome.Precipitation.RAIN : Biome.Precipitation.NONE;
        return intensity;
    }

    public double ceiling() { return ceiling; }

    public Biome.Precipitation at(ClientLevel level, BlockPos pos) {
        if (phase == null) return reads.biome(level, pos);
        // A dry biome can have a local shower, but an unloaded column must not acquire one.
        if (phase == Biome.Precipitation.NONE || !reads.loaded(level, pos)) return Biome.Precipitation.NONE;
        if (impacts && phase == Biome.Precipitation.RAIN && !reads.impact(level, pos)) return Biome.Precipitation.NONE;
        return phase;
    }
}
