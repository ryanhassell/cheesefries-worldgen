package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.minecraft.client.renderer.MappableRingBuffer;

/**
 * The GPU side of the shared per-frame state (CLOUD-RENDERER.md 2.1): the {@code CloudFrame} uniform ring buffer, mapped
 * and written in the {@code prepare} hook and rotated in {@code endFrame}, exactly as vanilla's cloud UBO is; plus the
 * sequential quad index buffer, made sure of before the main pass opens. Render thread only.
 */
public final class CloudGpuFrame implements AutoCloseable {
    private MappableRingBuffer ring;
    private boolean written;

    /** Writes this frame's values (prepare hook: no render pass open). */
    public void write(CloudFrameValues values) {
        if (ring == null) {
            ring = new MappableRingBuffer(() -> "rwg cloud frame", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE,
                    CloudFrameUniform.SIZE);
        }
        try (GpuBufferSlice.MappedView view = ring.currentBuffer().map(false, true)) {
            CloudFrameUniform.write(view.data(), values);
        }
        // getBuffer(n) may create or grow the shared index buffer, which is only legal with no pass open.
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(6);
        written = true;
    }

    /** The block written this frame, or null before the first write. */
    public GpuBuffer current() {
        return written && ring != null ? ring.currentBuffer() : null;
    }

    /** Rotates the ring (endFrame hook). */
    public void rotate() {
        if (ring != null) {
            ring.rotate();
        }
    }

    @Override
    public void close() {
        if (ring != null) {
            ring.close();
            ring = null;
        }
        written = false;
    }
}
