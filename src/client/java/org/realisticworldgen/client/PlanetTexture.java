package org.realisticworldgen.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.SamplerCache;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuSampler;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/** A writable map surface. ExternalTextureProvider holds the handle across reloads and leaves disposal to us. */
final class PlanetTexture implements AutoCloseable {
    private final TextureManager manager;
    private final Identifier id;
    private final NativeImage pixels;
    private final TextureResources resources;
    private boolean registered;

    PlanetTexture(TextureManager manager, Identifier id, String label, int width, int height) {
        this(manager, id, label, width, height, null);
    }

    static PlanetTexture terrain(TextureManager manager, Identifier id, int size) {
        return new PlanetTexture(manager, id, "Realistic Worldgen explored atlas", size, size,
                terrainSampler(RenderSystem.getSamplerCache()));
    }

    static PlanetTexture page(TextureManager manager, Identifier id, int size) {
        return new PlanetTexture(manager, id, size);
    }

    // The book only draws an accepted, full-size print. Reserve the surface at open,
    // but do not upload blank paper or publish uninitialized pixels to the manager.
    private PlanetTexture(TextureManager manager, Identifier id, int size) {
        this.manager = manager;
        this.id = id;
        pixels = new NativeImage(size, size, false);
        try {
            resources = pageResources(RenderSystem.getDevice(), size,
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
        } catch (RuntimeException | Error failure) {
            pixels.close();
            throw failure;
        }
    }

    static TextureResources pageResources(GpuDevice device, int size, GpuSampler sampler) {
        var texture = device.createTexture(() -> "Pocket Atlas", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM, size, size, 1, 1);
        try {
            return new TextureResources(texture, device.createTextureView(texture), sampler);
        } catch (RuntimeException | Error failure) {
            texture.close();
            throw failure;
        }
    }

    // Fractional previews and the final map share one sampler. Never blend the far edge of a cropped survey.
    static GpuSampler terrainSampler(SamplerCache cache) {
        return cache.getClampToEdge(FilterMode.LINEAR);
    }

    private PlanetTexture(TextureManager manager, Identifier id, String label, int width, int height, GpuSampler sampler) {
        this.manager = manager;
        this.id = id;
        pixels = new NativeImage(width, height, true);
        try {
            resources = sampler == null ? TextureResources.from2dImage(() -> label, pixels)
                    : TextureResources.from2dImage(() -> label, pixels, sampler);
            try {
                register();
            } catch (RuntimeException | Error failure) {
                resources.close();
                throw failure;
            }
        } catch (RuntimeException | Error failure) {
            pixels.close();
            throw failure;
        }
    }

    NativeImage getPixels() { return pixels; }

    private void register() {
        manager.registerProvider(id, new ExternalTextureProvider(resources));
        registered = true;
    }

    void upload() {
        pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), resources.texture());
        if (!registered) register();
    }

    @Override public void close() {
        if (registered) manager.release(id);
        resources.close();
        pixels.close();
    }
}
