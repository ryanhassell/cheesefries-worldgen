package org.realisticworldgen.client;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AtlasPageTransferTests {
    private static <T> T mock(Class<T> type, BiFunction<String, Object[], Object> call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> call.apply(method.getName(), args)));
    }

    @Test void openingOrAbandoningAnAtlasNeverEncodesBlankPixels() {
        for (int size : new int[]{64, 366, 512}) {
            var calls = new ArrayList<String>();
            var texture = mock(GpuTexture.class, (name, args) -> calls.add("texture." + name));
            var view = mock(GpuTextureView.class, (name, args) -> calls.add("view." + name));
            var sampler = mock(GpuSampler.class, (name, args) -> fail("borrowed sampler." + name));
            var device = mock(GpuDevice.class, (name, args) -> {
                calls.add(name);
                if (name.equals("createTexture")) {
                    assertEquals(GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, args[1]);
                    assertSame(GpuFormat.RGBA8_UNORM, args[2]);
                    assertEquals(List.of(size, size, 1, 1), List.of(args[3], args[4], args[5], args[6]));
                    return texture;
                }
                assertEquals("createTextureView", name);
                assertSame(texture, args[0]);
                return view;
            });
            var page = PlanetTexture.pageResources(device, size, sampler);
            assertSame(sampler, page.sampler());
            page.close();
            assertEquals(List.of("createTexture", "createTextureView", "texture.close", "view.close"), calls);
        }
    }

    @Test void aFailedViewLeavesNoUnownedTexture() {
        var calls = new ArrayList<String>();
        var texture = mock(GpuTexture.class, (name, args) -> calls.add(name));
        var device = mock(GpuDevice.class, (name, args) -> {
            if (name.equals("createTexture")) return texture;
            assertEquals("createTextureView", name);
            throw new IllegalStateException();
        });
        assertThrows(IllegalStateException.class, () -> PlanetTexture.pageResources(device, 366, null));
        assertEquals(List.of("close"), calls);
    }
}
