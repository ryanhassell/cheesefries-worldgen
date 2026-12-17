package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * {@link TileStore}'s device calls on the real 26.3 device (spike: {@code CloudGpuSpike.TileMesh}). A buffer is created
 * with {@code USAGE_VERTEX | USAGE_COPY_DST} and rewritten in place with {@code CommandEncoder.writeToBuffer}, which is
 * only legal while no render pass is open: call {@link TileStore#drain} from the {@code prepare} hook. Render thread
 * only.
 */
public final class GpuTileBuffers implements TileStore.Gpu<GpuBuffer> {
    /** A fresh encoder per write, as vanilla and the spike do (an encoder is not kept across frames). */
    private static CommandEncoder encoder() {
        return RenderSystem.getDevice().createCommandEncoder();
    }

    @Override
    public GpuBuffer create(String label, long capacity) {
        return RenderSystem.getDevice().createBuffer(() -> label, GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, capacity);
    }

    @Override
    public void write(GpuBuffer buffer, byte[] data, int length) {
        int n = Math.max(0, Math.min(length, data.length));
        if (n == 0 || buffer.size() < n) {
            return;
        }
        ByteBuffer direct = MemoryUtil.memAlloc(n);
        try {
            direct.put(data, 0, n).flip();
            encoder().writeToBuffer(buffer.slice(0, n), direct);
        } finally {
            MemoryUtil.memFree(direct);
        }
    }

    @Override
    public void close(GpuBuffer buffer) {
        if (buffer != null && !buffer.isClosed()) {
            buffer.close();
        }
    }
}
