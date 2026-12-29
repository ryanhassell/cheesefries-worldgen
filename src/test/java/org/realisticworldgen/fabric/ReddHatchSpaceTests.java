package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReddHatchSpaceTests {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static final BlockPos TAIL=new BlockPos(-4380,100,4449);

    private static LevelReader column(BlockState cover) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class},(proxy,method,args)->{
                    var pos=(BlockPos)args[0];
                    assertEquals(TAIL.getX(),pos.getX());
                    assertEquals(TAIL.getZ(),pos.getZ());
                    var state=switch(pos.getY()-TAIL.getY()) {
                        case 1 -> cover;
                        case 2 -> Blocks.WATER.defaultBlockState();
                        case 3 -> Blocks.AIR.defaultBlockState();
                        default -> throw new AssertionError(pos);
                    };
                    return switch(method.getName()) {
                        case "getBlockState" -> state;
                        case "getFluidState" -> state.getFluidState();
                        default -> throw new AssertionError(method);
                    };
                });
    }

    @Test void aWetSolidInTheFryCellCannotHostEggsButOpenPlantCoverCan() {
        // As in WetSandTests, install the missing standalone water tag only for this test.
        var registry=BuiltInRegistries.FLUID;
        var previous=registry.getTags().collect(Collectors.toMap(t->t.key(),t->t.stream().toList()));
        List<Holder<Fluid>> water=List.of(registry.wrapAsHolder(Fluids.WATER));
        try {
            registry.prepareTagReload(new TagLoader.LoadResult<>(Registries.FLUID,Map.of(FluidTags.WATER,water))).apply();
            for(var block:List.of(Blocks.WATER,Blocks.SEAGRASS,Blocks.KELP)) {
                var level=column(block.defaultBlockState());
                assertEquals(102,Redds.surfaceY(level,TAIL));
            }
            var roots=Blocks.MANGROVE_ROOTS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
            assertTrue(roots.getFluidState().is(FluidTags.WATER));
            assertEquals(-1,Redds.surfaceY(column(roots),TAIL));
            assertTrue(Redds.smothered(column(roots),TAIL));
        } finally {
            registry.prepareTagReload(new TagLoader.LoadResult<>(Registries.FLUID,previous)).apply();
        }
    }
}
