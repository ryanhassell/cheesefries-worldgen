package org.realisticworldgen.client;

import com.mojang.blaze3d.systems.SamplerCache;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainSamplerTests {
    @Test void fractionalPreviewsAndCommittedTerrainUseTheSameClampedSingleLevelFilter() {
        var cache = new SamplerCache() {
            int calls;
            @Override public GpuSampler getSampler(AddressMode u, AddressMode v, FilterMode min,
                                                    FilterMode mag, boolean mipmaps) {
                calls++;
                assertEquals(AddressMode.CLAMP_TO_EDGE, u);
                assertEquals(AddressMode.CLAMP_TO_EDGE, v);
                assertEquals(FilterMode.LINEAR, min);
                assertEquals(FilterMode.LINEAR, mag);
                assertFalse(mipmaps);
                return null;
            }
        };
        PlanetTexture.terrainSampler(cache);
        assertEquals(1, cache.calls);
    }
}
