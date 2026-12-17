package org.realisticworldgen.client.clouds;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.oit.OitRenderPassProvider;
import net.minecraft.client.renderer.oit.OitStage;

/**
 * One style's renderer behind {@link CloudStyleRouter} (CLOUD-RENDERER.md 1.1 and 2): A "Vanilla, evolved", B "Puffy
 * voxel" or C "Soft volumetric". The router calls these from the four CloudRenderer hooks; a backend never touches the
 * level and never throws out of a hook. CR12, CR15 and CR18 implement it; CR9 ships only the seam, and CR20 adds the
 * switch and fallback questions ({@link #nearReady}, {@link #fallbackReason}). Each style registers a
 * {@link CloudStyleRouter.BackendFactory} naming its pipelines, so the router compiles them before it creates the backend.
 *
 * <p>Two backends run at once during a style switch (the old one draws, the new one warms up), both on the router's
 * shared tile store: their store keys must never collide (style A's are process-unique handles).
 */
public interface CloudBackend extends AutoCloseable {
    /** The prepare hook: no render pass is open, so uploads and offscreen passes go here. */
    void prepare(CloudStyleRouter.Frame frame);

    /** Classic transparency, inside vanilla's main pass at the cloud slot. */
    void render(RenderPass pass, CloudStyleRouter.Frame frame);

    /** Improved transparency, once per OIT stage. */
    void renderOit(OitStage stage, GpuTextureView mainDepth, OitRenderPassProvider.Parameters params, CloudStyleRouter.Frame frame);

    /** The endFrame hook: rotate ring buffers. */
    void endFrame();

    /** The current meshed low deck. A backend without a voxel deck returns no face. */
    default LowDeck lowDeck(boolean merged) { return LowDeck.CLEAR; }

    /**
     * Whether this backend has every tile within 2.2 km on the GPU, so a style switch can hand over to it (design 3.4).
     * The router asks while the backend is being warmed up behind the old one; after 2 s it takes over regardless.
     */
    default boolean nearReady() {
        return true;
    }

    /**
     * Non-null when this backend gives up for the session after its own step-down (design 2.3, 2.4: VRAM or worker
     * backlog over budget, march time over 4 ms at quarter resolution), with the reason the option tooltip shows after
     * "because", for example "this graphics card took 6.1 ms per frame". The router then falls back down the chain (2.5).
     */
    default String fallbackReason() {
        return null;
    }

    /** Frees every GPU object (style switch, level or source change, teardown). */
    @Override
    void close();
}
