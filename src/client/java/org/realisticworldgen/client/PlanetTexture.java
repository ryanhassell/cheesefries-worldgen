package org.realisticworldgen.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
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

    PlanetTexture(TextureManager manager, Identifier id, String label, int width, int height) {
        this.manager = manager;
        this.id = id;
        pixels = new NativeImage(width, height, true);
        try {
            resources = TextureResources.from2dImage(() -> label, pixels);
            try {
                manager.registerProvider(id, new ExternalTextureProvider(resources));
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

    void upload() {
        pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), resources.texture());
    }

    @Override public void close() {
        manager.release(id);
        resources.close();
        pixels.close();
    }
}
