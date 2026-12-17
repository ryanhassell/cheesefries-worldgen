package org.realisticworldgen.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.realisticworldgen.client.DustWallRenderer;
import org.realisticworldgen.client.SalarMirror;
import org.realisticworldgen.client.SurfRenderer;
import org.realisticworldgen.client.TrackDecals;
import org.realisticworldgen.client.StormFunnelRenderer;
import org.realisticworldgen.client.StormShadowRenderer;
import org.realisticworldgen.client.WispRenderer;
import org.realisticworldgen.client.WeatherLoggedCoverRenderer;
import org.realisticworldgen.client.WeatherSurfaceCoatingRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R379, and R384 with it. The one place the mod's own sheets of water touch the game's renderer.
 *
 *  Everything the level draws that is not a chunk of terrain -- entities, block entities, particles, the block
 *  outline -- is handed to a collector in this one method, and drawn from it in the order its render types ask for.
 *  Joining that queue rather than drawing at some point of our own choosing is what makes the surf behave: it is
 *  sorted with everything else translucent, it is fogged and lit like everything else, and it costs one injection.
 *
 *  Nothing is changed and nothing is cancelled. */
@Mixin(LevelRenderer.class)
public class SurfLevelRendererMixin {
    @Inject(method="submitFeatures",at=@At("TAIL"))
    private void realistic_worldgen$surf(LevelRenderState level,SubmitNodeCollector collector,boolean outline,CallbackInfo info) {
        SurfRenderer.submit(level,collector);
        // R384. The salar's mirror, drawn the same way and for the same reasons: its own sheet over vanilla's water,
        // submitted with everything else translucent, changing nothing about the water under it.
        SalarMirror.submit(level,collector);
        StormShadowRenderer.submit(level,collector);
        WispRenderer.submit(level,collector);
        StormFunnelRenderer.submit(level,collector);
        DustWallRenderer.submit(level,collector);
        WeatherLoggedCoverRenderer.submit(level,collector);
        WeatherSurfaceCoatingRenderer.submit(level,collector);
        // SF2-5. The ground marks animals leave (sidewinder J-marks, snail glisten): a ring of at most 256 quads.
        TrackDecals.submit(level,collector);
    }
}
