package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LevelChunkHeights;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.style.a.StyleABackend;

/**
 * Style A's view of the game (task CR12): the atmosphere cloud source of {@link CloudSources#active()}, its integrated
 * cloud-space drift ({@link CloudSources#drift}) as every layer group's drift, the level's clock, a heightmap snapshot, the
 * first-data ramp and the Cloud Detail option. Render thread only; missing state reads as "no data", never as an exception.
 */
public final class StyleACloudEnvironment implements StyleABackend.Environment {
    private final GroundSnapshot.Cache groundCache = new GroundSnapshot.Cache();
    private ClientLevel level;

    private ClientLevel level() {
        ClientLevel now = Minecraft.getInstance().level;
        if (now != level) {
            level = now;
            groundCache.clear();
        }
        return now;
    }

    @Override
    public CloudSource source() {
        if (level() == null) {
            return null;
        }
        // The selector answers the live atmosphere source on a planet level and null elsewhere (P2-5).
        return CloudSources.active();
    }

    @Override
    public SceneSnapshot.Drift drift(int group) {
        ClientLevel l = level();
        CloudMotion.Offset offset = l == null ? null : CloudSources.drift(l);
        return offset == null ? SceneSnapshot.Drift.ZERO : new SceneSnapshot.Drift(offset.x(), offset.z());
    }

    @Override
    public double dayTime(float partialTicks) {
        ClientLevel l = level();
        return l == null ? 6000 : l.getDefaultClockTime() + partialTicks;
    }

    @Override
    public GroundSnapshot ground(double camX, double camZ) {
        ClientLevel l = level();
        if (l == null) {
            return GroundSnapshot.EMPTY;
        }
        int radius = Math.min(GroundSnapshot.MAX_RADIUS_CHUNKS, Minecraft.getInstance().options.getEffectiveRenderDistance());
        return groundCache.capture(new LevelChunkHeights(l), camX, camZ, radius);
    }

    @Override
    public double intro() {
        ClientLevel l = level();
        return l == null ? 0 : CloudSources.intro(l);
    }

    /** The Cloud Detail option, or Low under vanilla's FAST clouds (the router's effective detail, design 3.3). */
    @Override
    public CloudDetail detail() {
        return CloudStyleRouter.effectiveDetail();
    }
}
