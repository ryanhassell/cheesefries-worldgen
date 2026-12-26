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
    private static long fieldOwner;

    private ShadowMaskSource() {}

    static void forget() {
        level = null;
        field = null;
        source = null;
        mask = null;
        builtAt = Long.MIN_VALUE;
    }

    private static CloudSource liveSource() {
        if (!CloudStyleRouter.owns() || CloudStyleRouter.activeStyle() == null) return null;
        // active() checks the client guard. The same source can lose its frame or change key.
        CloudSource active = CloudSources.active();
        return active != null && active.ready() ? active : null;
    }

    private static boolean matches(ClientLevel world, CloudSource active) {
        return active != null && world == level && active == source && field != null
                && fieldOwner == active.sourceId() && field.seed() == active.geometrySeed();
    }

    /** Terrain tiles must never outlive the mask they were sampled from. */
    static boolean stillLive(ClientLevel world, ShadowMask previous) {
        return previous != null && previous == mask && matches(world, liveSource());
    }

    /** The shared mask, or null when the current backend or source cannot draw clouds. */
    static ShadowMask current(Air.State s) {
        CloudSource active = s == null || s.level == null ? null : liveSource();
        if (active == null) {
            forget();
            return null;
        }
        if (!matches(s.level, active)) {
            forget();
            level = s.level;
            source = active;
            fieldOwner = active.sourceId();
            field = new CumulusField(active.geometrySeed());
        }
        if (mask != null && !ShadowMask.due(builtAt, s.time)) {
            return mask;
        }
        CloudMotion.Offset drift = CloudSources.drift(s.level);
        if (drift == null) {
            forget();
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
