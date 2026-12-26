package org.realisticworldgen.fabric.mob;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WetSandTests {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static final BlockPos BANK=new BlockPos(15,63,-1);

    /** Only chunk (0,-1) is present. No lookup may reach a second chunk. */
    private static LevelAccessor shore(BlockPos wet) {
        return (LevelAccessor)Proxy.newProxyInstance(LevelAccessor.class.getClassLoader(),
                new Class<?>[]{LevelAccessor.class},(proxy,method,args)->{
                    var pos=(BlockPos)args[0];
                    boolean present=(pos.getX()>>4)==0&&(pos.getZ()>>4)==-1;
                    if(method.getName().equals("hasChunkAt"))return present;
                    assertTrue(present,()->"Unloaded shoreline read at "+pos);
                    var state=(pos.equals(wet)?Blocks.WATER:pos.equals(BANK)?Blocks.SAND:Blocks.AIR).defaultBlockState();
                    return switch(method.getName()) {
                        case "getBlockState" -> state;
                        case "getFluidState" -> state.getFluidState();
                        default -> throw new AssertionError(method);
                    };
                });
    }

    @Test void boundarySandDoesNotReadWaterFromUnloadedNeighbors() {
        assertFalse(MobSpawns.wetSand(shore(BANK.south()),BANK));
        assertFalse(MobSpawns.wetSand(shore(BANK.east()),BANK));
        assertFalse(MobSpawns.wetSand(shore(BANK),BANK.east()));
    }

    @Test void availableSidesAndHighWaterStillCount() {
        // The standalone unit bootstrap has no datapack fluid tags.
        var registry=BuiltInRegistries.FLUID;
        var previous=registry.getTags().collect(Collectors.toMap(t->t.key(),t->t.stream().toList()));
        List<Holder<Fluid>> water=List.of(registry.wrapAsHolder(Fluids.WATER));
        try {
            registry.prepareTagReload(new TagLoader.LoadResult<>(Registries.FLUID,Map.of(FluidTags.WATER,water))).apply();
            for(var wet:new BlockPos[]{BANK.west(),BANK.north(),BANK.above(),BANK.above(2),BANK.below()})
                assertTrue(MobSpawns.wetSand(shore(wet),BANK),wet.toString());
            assertFalse(MobSpawns.wetSand(shore(BANK.above(3)),BANK));
        } finally {
            registry.prepareTagReload(new TagLoader.LoadResult<>(Registries.FLUID,previous)).apply();
        }
    }
}
