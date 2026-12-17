package org.realisticworldgen.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.oit.OitRenderPassProvider;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.client.clouds.CloudStyleRouter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The cloud renderer's hook (CLOUD-RENDERER.md 2.1): the four CloudRenderer entry points LevelRenderer calls in 26.3,
 * with the descriptors {@code javap} prints for the 26.3 client jar (spike {@code CloudHookSpikeMixin}). LevelRenderer
 * calls none of them when Clouds is OFF or the dimension's cloud colour has alpha 0, so vanilla's Clouds OFF switches
 * every style off with no code of ours.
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

    /** Classic transparency: inside the main RenderPass after translucent terrain, before weather and world border. */
    @Inject(method = "render(Lnet/minecraft/client/CloudStatus;Lcom/mojang/renderpearl/api/commands/RenderPass;)V", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$render(CloudStatus status, RenderPass pass, CallbackInfo ci) {
        try {
            if (CloudStyleRouter.render(status, pass)) ci.cancel();
        } catch (Throwable t) {
            org.realisticworldgen.client.ClientAtmosphereGuard.failure(org.realisticworldgen.client.CloudSources.atmosphereSelectedForGuard(), "CloudStyleRouter.render", t);
        }
    }

    /** Improved transparency: once per OIT stage, after terrain and features of that stage. */
    @Inject(method = "renderOit", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$renderOit(CloudStatus status, OitStage stage, GpuTextureView mainDepth,
                                              OitRenderPassProvider.Parameters params, CallbackInfo ci) {
        try {
            if (CloudStyleRouter.renderOit(status, stage, mainDepth, params)) ci.cancel();
        } catch (Throwable t) {
            org.realisticworldgen.client.ClientAtmosphereGuard.failure(org.realisticworldgen.client.CloudSources.atmosphereSelectedForGuard(), "CloudStyleRouter.renderOit", t);
        }
    }

    /** Once per frame after the level: ring-buffer rotation (vanilla rotates its cloud UBO here). Not cancelled. */
    @Inject(method = "endFrame", at = @At("HEAD"))
    private void realistic_worldgen$endFrame(CallbackInfo ci) {
        CloudStyleRouter.endFrame();
    }
}
