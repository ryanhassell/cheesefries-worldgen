package org.realisticworldgen.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * In 26.4.1, LevelRenderer calls prepare, render and endFrame for both transparency modes. It
 * skips prepare and render when Clouds is OFF or the dimension's cloud colour has alpha 0.
 * endFrame still runs, so the router can retire resources from the previous level.
 *
 * <p>Replaces {@code VanillaCloudSuppressionMixin}, keeping its rule: on a planet level vanilla's flat clouds never draw
 * ({@link CloudStyleRouter#suppressVanilla()}), whoever draws the planet's clouds. Other dimensions keep vanilla clouds.
 */
@Mixin(CloudRenderer.class)
public final class CloudRendererHookMixin {
    /** Inside LevelRenderer's "main" frame pass, before the Solid/Main RenderPass opens: uploads and the march go here. */
    @Inject(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$prepare(int color, CloudStatus status, float bottomY, int range, Vec3 camera,
                                            long gameTime, float partialTicks, CallbackInfo ci) {
        try {
            if (CloudStyleRouter.prepare(color, status, bottomY, range, camera, gameTime, partialTicks)) ci.cancel();
        } catch (Throwable t) {
            org.realisticworldgen.client.ClientAtmosphereGuard.failure(org.realisticworldgen.client.CloudSources.atmosphereSelectedForGuard(), "CloudStyleRouter.prepare", t);
        }
    }

    /** Draw into the main pass or the dedicated cloud target that vanilla composites during OIT. */
    @Inject(method = "render(Lnet/minecraft/client/CloudStatus;Lcom/mojang/renderpearl/api/commands/RenderPass;)V", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$render(CloudStatus status, RenderPass pass, CallbackInfo ci) {
        try {
            if (CloudStyleRouter.render(status, pass)) ci.cancel();
        } catch (Throwable t) {
            org.realisticworldgen.client.ClientAtmosphereGuard.failure(org.realisticworldgen.client.CloudSources.atmosphereSelectedForGuard(), "CloudStyleRouter.render", t);
        }
    }

    /** Once per frame after the level: ring-buffer rotation (vanilla rotates its cloud UBO here). Not cancelled. */
    @Inject(method = "endFrame", at = @At("HEAD"))
    private void realistic_worldgen$endFrame(CallbackInfo ci) {
        CloudStyleRouter.endFrame();
    }
}
