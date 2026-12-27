package org.realisticworldgen.fabric;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GeneratedCanopySnowTests {
    private static PalettedContainerFactory factory;

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        registry.register(Biomes.PLAINS, new Biome.BiomeBuilder().temperature(-.5f).downfall(.6f)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build())
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY).build(),
                RegistrationInfo.BUILT_IN);
        registry.freeze();
        factory = PalettedContainerFactory.create(registry);
    }

    private static class Plot extends ProtoChunk {
        final Map<BlockPos, Integer> writes = new LinkedHashMap<>();
        Plot() {
            super(new ChunkPos(-1, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(128, 32), factory, null);
        }
        // Capture ownership writes without loading the mod's block registry.
        @Override public BlockState setBlockState(BlockPos pos, BlockState state) {
            assertTrue(state.is(Blocks.SNOW));
            assertNull(writes.put(pos.immutable(), state.getValue(SnowLayerBlock.LAYERS)));
            return getBlockState(pos);
        }
    }

    @Test void atlasChecksOnlyTheIceAndSourceUnderTheSurfaceWithoutMovingTheProbe() {
        var chunk = new Plot();
        var top = new BlockPos.MutableBlockPos(-1, 144, 0);
        chunk.setBlockState(top.below(), Blocks.WATER.defaultBlockState(), 0);
        for (var ice : new net.minecraft.world.level.block.Block[]{Blocks.ICE, Blocks.BRITTLE_ICE, Blocks.FROSTED_ICE}) {
            chunk.setBlockState(top, ice.defaultBlockState(), 0);
            assertTrue(AtlasWater.isFrozen(chunk, top, chunk.getBlockState(top)));
            assertTrue(AtlasWater.isFrozen(chunk, top.above(), Blocks.SNOW.defaultBlockState()));
            assertEquals(new BlockPos(-1, 144, 0), top);
        }
        assertFalse(AtlasWater.isFrozen(chunk, top, Blocks.PACKED_ICE.defaultBlockState()));
        assertFalse(AtlasWater.isFrozen(chunk, top, Blocks.BLUE_ICE.defaultBlockState()));
        assertFalse(AtlasWater.isFrozen(chunk, top, Blocks.WATER.defaultBlockState()));
        chunk.setBlockState(top.below(), Blocks.WATER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 1), 0);
        assertFalse(AtlasWater.isFrozen(chunk, top, Blocks.ICE.defaultBlockState()));
        chunk.setBlockState(top.below(), Blocks.STONE.defaultBlockState(), 0);
        chunk.setBlockState(top.below(2), Blocks.WATER.defaultBlockState(), 0);
        assertFalse(AtlasWater.isFrozen(chunk, top, Blocks.BRITTLE_ICE.defaultBlockState()));
    }

    @Test void weatherLeavesBrittlePitRoofsExposedButStillAllowsSnowOverLakeIce() {
        var chunk = new Plot();
        var top = new BlockPos(-1, 144, 0);
        var cap = Blocks.BRITTLE_ICE.defaultBlockState();
        chunk.setBlockState(top, cap, 0);
        assertTrue(SurfaceSnowBlock.brittleRoof(cap, chunk, top.above()));
        chunk.setBlockState(top.below(), Blocks.WATER.defaultBlockState(), 0);
        assertFalse(SurfaceSnowBlock.brittleRoof(cap, chunk, top.above()));
    }

    @Test void snowOnLateLeavesAndBelowThemIsFoundWithoutTaggingCaveSnow() {
        var chunk = new Plot();
        var ground = new BlockPos(-1, 144, 0);
        chunk.setPersistedStatus(ChunkStatus.BIOMES);
        chunk.setBlockState(ground, Blocks.DIRT.defaultBlockState(), 0);
        chunk.setBlockState(ground.below(6), Blocks.SNOW.defaultBlockState(), 0);
        Heightmap.primeHeightmaps(chunk, ChunkStatus.FINAL_HEIGHTMAPS);
        Heightmap.copyHeightmap(chunk, Heightmap.Types.WORLD_SURFACE, Heightmap.Types.WORLD_SURFACE_WG);
        chunk.setPersistedStatus(ChunkStatus.TERRAIN);
        chunk.setBlockState(ground.above(), Blocks.SNOW.defaultBlockState(), 0);
        chunk.setBlockState(ground.above(6), Blocks.SPRUCE_LEAVES.defaultBlockState(), 0);
        chunk.setBlockState(ground.above(7), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3), 0);
        assertEquals(144, Heights.top(chunk, Heightmap.Types.WORLD_SURFACE_WG, 15, 0));
        // The standalone registry lacks motion tags. Use the known floor of this flat plot.
        Heightmap.copyHeightmap(chunk, Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES);
        assertEquals(151, Heights.top(chunk, Heightmap.Types.WORLD_SURFACE, 15, 0));
        PlanetChunkGenerator.ownGeneratedSurfaceSnow(chunk, Blocks.SNOW.defaultBlockState());
        assertEquals(Map.of(ground.above(), 1, ground.above(7), 3), chunk.writes);
    }

    @Test void glassOverAnExistingLayerTransmitsSkylightButStopsFreshSnow() {
        var chunk = new Plot();
        chunk.setPersistedStatus(ChunkStatus.BIOMES);
        var roof = new BlockPos(-1, 149, 0);
        chunk.setBlockState(roof, Blocks.GLASS.defaultBlockState(), 0);
        Heightmap.primeHeightmaps(chunk, ChunkStatus.FINAL_HEIGHTMAPS);
        // No tags in standalone bootstrap. With only glass and air these maps have the same top.
        Heightmap.copyHeightmap(chunk, Heightmap.Types.WORLD_SURFACE, Heightmap.Types.MOTION_BLOCKING);
        chunk.initializeLightSources();
        var level = (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class}, (self, method, args) -> switch (method.getName()) {
                    case "getBrightness" -> {
                        assertSame(LightLayer.SKY, args[0]);
                        var p = (BlockPos) args[1];
                        yield p.getY() >= chunk.getSkyLightSources().getLowestSourceY(p.getX() & 15, p.getZ() & 15) ? 15 : 0;
                    }
                    case "getHeight" -> {
                        assertSame(Heightmap.Types.MOTION_BLOCKING, args[0]);
                        yield Heights.free(chunk, Heightmap.Types.MOTION_BLOCKING, (int) args[1], (int) args[2]);
                    }
                    default -> InvocationHandler.invokeDefault(self, method, args);
                });
        assertTrue(level.canSeeSky(roof.below(4)));
        assertFalse(SurfaceSnowProjectionService.receivesSnow(level, roof.below(4)));
        assertFalse(SurfaceSnowProjectionService.receivesSnow(level, roof));
        assertTrue(SurfaceSnowProjectionService.receivesSnow(level, roof.above()));
        assertTrue(SurfaceSnowProjectionService.receivesSnow(level, roof.west().below(4)));
    }

    @Test void openGroundIsTaggedOnlyOnceAndSnowBlocksStayPermanent() {
        var chunk = new Plot();
        chunk.setPersistedStatus(ChunkStatus.TERRAIN);
        var ground = new BlockPos(-16, 144, 0);
        chunk.setBlockState(ground, Blocks.STONE.defaultBlockState(), 0);
        chunk.setBlockState(ground.above(), Blocks.SNOW.defaultBlockState(), 0);
        chunk.setBlockState(ground.east(), Blocks.SNOW_BLOCK.defaultBlockState(), 0);
        PlanetChunkGenerator.ownGeneratedSurfaceSnow(chunk, Blocks.SNOW.defaultBlockState());
        assertEquals(Map.of(ground.above(), 1), chunk.writes);
    }
}
