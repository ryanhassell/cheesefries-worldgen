package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.ShadowMask;

/**
 * The render-thread holder of the shared {@link ShadowMask} (CLOUD-RENDERER.md 1.8, CR8). It rebuilds the mask every
 * {@link ShadowMask#REBUILD_TICKS} ticks from the cloud source, and it answers only while {@link CloudStyleRouter#owns()}.
 * The shadows, rays and halos read nothing else (CR25 retired the Wave-1 prisms).
 *
 * <p>The source is the atmosphere cloud source of {@link CloudSources#active()}. The cumulus drift is the integrated
 * cloud-space drift ({@link CloudSources#drift}), the one the tiles are placed with, so a cloud's shadow lies under the
 * cloud the player sees.
 *
 * <p>Render thread only, like every consumer. Nothing here throws: a missing level or source answers null.
 */
final class ShadowMaskSource {
    private static ShadowMask mask;
    private static long builtAt = Long.MIN_VALUE;
    private static ClientLevel level;
    private static CloudSource source;
    private static CumulusField field;

    private ShadowMaskSource() {}

    /**
     * The shared mask for this frame, or null when the mod's renderer does not own the sky, or when the source has no data.
     * A null answer means the caller draws no cloud shadow, ray or halo.
     */
    static ShadowMask current(Air.State s) {
        if (s == null || s.level == null || !CloudStyleRouter.owns()) {
            return null;
        }
        if (s.level != level) {
            level = s.level;
            field = null;
            mask = null;
            builtAt = Long.MIN_VALUE;
        }
        if (mask != null && !ShadowMask.due(builtAt, s.time)) {
            return mask;
        }
        CloudSource active = CloudSources.active();
        if (active == null) {
            return null;
        }
        if (active != source) {
            // The first frame, or the level changed: the mask follows the source the renderer draws.
            source = active;
            field = null;
            mask = null;
        }
        if (!source.ready()) {
            return null;
        }
        long key = source.sourceId();
        if (field == null || field.seed() != key) {
            field = new CumulusField(key);
        }
        CloudMotion.Offset drift = CloudSources.drift(s.level);
        if (drift == null) {
            return null;
        }
        if (mask == null) {
            mask = new ShadowMask();
        }
        mask.rebuild(source, field, drift.x(), drift.z(), s.x, s.z, Double.NaN);
        builtAt = s.time;
        return mask;
    }
}
