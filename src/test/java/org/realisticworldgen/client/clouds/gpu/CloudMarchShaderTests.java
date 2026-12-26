package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.pipeline.GlslCompiler;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.HintsAndWorkarounds;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.frontend.shaders.SPIRVModule;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResourcesBuilder;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;

import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CloudMarchShaderTests {
    /** Use the actual shader files, defines, includes, bind groups and 26.4.1 compiler, without opening a window. */
    @Test void bothMarchVariantsCompileWithinBudgetAndAllStandbyShadersCompile() throws Exception {
        var pack = new VanillaPackResourcesBuilder().pushJarResources()
                .pushAssetPath(PackType.CLIENT_RESOURCES, Path.of("src/main/resources/assets"))
                .exposeNamespace("minecraft", "realistic_worldgen")
                .build(new PackLocationInfo("clouds", Component.empty(), PackSource.DEFAULT, Optional.empty()));
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(pack.fullResources()));
             var compiler = new GlslCompiler()) {
            assertFalse(CloudPipelines.MARCH.getShaderDefines().flags().contains("RWG_REFERENCE_MARCH"));
            assertTrue(CloudPipelines.MARCH_REFERENCE.getShaderDefines().flags().contains("RWG_REFERENCE_MARCH"));
            var pipelines = new java.util.LinkedHashSet<>(CloudPipelines.FOREGROUND);
            assertTrue(pipelines.add(CloudPipelines.MARCH));
            assertTrue(pipelines.add(CloudPipelines.MARCH_REFERENCE));
            assertTrue(pipelines.containsAll(CloudPipelines.all().values()));
            for (var pipeline : pipelines) {
                try (var files = CloudPipelines.ShaderFiles.read(resources, pipeline)) {
                    for (boolean zeroToOne : new boolean[]{false, true}) {
                        check(compiler, pipeline, files, zeroToOne);
                    }
                }
            }
        }
    }

    private static void check(GlslCompiler compiler, RenderPipeline pipeline, CloudPipelines.ShaderFiles files,
                              boolean zeroToOne) throws Exception {
        var features = new DeviceFeatures(false, false, true, false, false, false, false, false, false);
        var hints = new HintsAndWorkarounds(false, false, false, false);
        var info = new DeviceInfo("test", "none", "none", zeroToOne, "none", 1f, null,
                features, Set.of(), hints, DeviceType.OTHER);
        var bindings = BindGroupLayout.flattenUniforms(pipeline.getBindGroupLayouts()).stream()
                .map(BindGroupLayout.UniformDescription::name).toList();
        for (var entry : pipeline.getShaders().entrySet()) {
            var id = entry.getValue();
            var type = entry.getKey();
            var code = compiler.compileToSpv(id.toString(), files.getShader(id, type), type,
                    pipeline.getShaderDefines(), files, info);
            try (var module = new SPIRVModule(id.toString(), code, type, "main")) {
                for (var descriptor : module.reflect().descriptors()) {
                    assertTrue(bindings.contains(descriptor.name()), descriptor.name());
                }
                if (type != ShaderType.FRAGMENT || CloudPipelines.FOREGROUND.contains(pipeline)) continue;
                long expanded = expandedInstructions(code.asIntBuffer());
                long limit = pipeline == CloudPipelines.MARCH ? 150_000 : 600_000;
                System.out.printf("%s: %,d expanded instructions%n", pipeline.getLocation(), expanded);
                assertTrue(expanded > 0 && expanded < limit, () -> pipeline.getLocation() + " size " + expanded);
            }
        }
    }

    // A driver can inline a large function at every call site. Raw SPIR-V size hid the original 2.3 million
    // instructions. Count the instructions reachable from main, adding a callee's full size at each OpFunctionCall.
    private static long expandedInstructions(IntBuffer words) {
        Map<Integer, Function> functions = new HashMap<>();
        int entry = 0;
        Function current = null;
        for (int at = 5; at < words.limit(); ) { // SPIR-V has a five-word header.
            int length = words.get(at) >>> 16;
            int op = words.get(at) & 0xffff;
            assertTrue(length > 0 && at + length <= words.limit());
            if (op == 15) entry = words.get(at + 2); // OpEntryPoint
            if (op == 54) { // OpFunction
                current = new Function();
                functions.put(words.get(at + 2), current);
            }
            if (current != null) {
                current.instructions++;
                if (op == 57) current.calls.add(words.get(at + 3)); // OpFunctionCall
                if (op == 56) current = null; // OpFunctionEnd
            }
            at += length;
        }
        return functions.get(entry).expanded(functions);
    }

    private static final class Function {
        int instructions;
        final List<Integer> calls = new ArrayList<>();
        long total;
        long expanded(Map<Integer, Function> functions) {
            if (total == 0) {
                total = instructions;
                for (int call : calls) total += functions.get(call).expanded(functions);
            }
            return total;
        }
    }
}
