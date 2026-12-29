package org.realisticworldgen.client;

import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaterfallSprayTests {
    private static final class Column implements BlockGetter {
        final int x;
        BlockState base,above;
        Column(int x,BlockState base,BlockState above){this.x=x;this.base=base;this.above=above;}
        @Override public int getMinY(){return -64;}
        @Override public int getHeight(){return 384;}
        @Override public BlockEntity getBlockEntity(BlockPos p){throw new AssertionError(p);}
        @Override public FluidState getFluidState(BlockPos p){return getBlockState(p).getFluidState();}
        @Override public BlockState getBlockState(BlockPos p){
            assertEquals(x,p.getX());
            assertEquals(-1,p.getZ());
            return switch(p.getY()){
                case 64 -> base;
                case 65 -> above;
                default -> throw new AssertionError(p);
            };
        }
    }

    private static double height(Column pool,Column side){
        return WaterfallSpray.surface(pool,side,new BlockPos.MutableBlockPos(),-1,64,-1,0,-1);
    }

    @Test void cachedFootMustStillHitWaterBesideLoadedAir() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var registry=BuiltInRegistries.FLUID;
        var old=registry.getTags().collect(Collectors.toMap(t->t.key(),t->t.stream().toList()));
        var tags=new HashMap<>(old);
        tags.put(FluidTags.WATER,List.of(registry.wrapAsHolder(Fluids.WATER)));
        try {
            registry.prepareTagReload(new TagLoader.LoadResult<>(Registries.FLUID,tags)).apply();
            var water=Blocks.WATER.defaultBlockState();
            var falling=water.setValue(LiquidBlock.LEVEL,8);
            var running=water.setValue(LiquidBlock.LEVEL,1);
            var air=Blocks.AIR.defaultBlockState();
            var ice=Blocks.ICE.defaultBlockState();
            var pool=new Column(-1,water,falling);
            var side=new Column(0,water,air);
            assertEquals(65,height(pool,side));
            assertTrue(Double.isNaN(height(null,side)));
            assertTrue(Double.isNaN(height(pool,null)));
            for(var blocked:List.of(ice,air,falling,Blocks.LAVA.defaultBlockState())){
                pool.base=blocked;
                assertTrue(Double.isNaN(height(pool,side)));
            }
            pool.base=running; // footAt also accepts a flowing, non-falling landing
            assertEquals(65,height(pool,side));
            for(var calm:List.of(water,running,ice,air)){
                pool.above=calm;
                assertTrue(Double.isNaN(height(pool,side)));
            }
            pool.above=falling;
            side.above=ice;
            assertTrue(Double.isNaN(height(pool,side)));
            side.above=air;
            assertEquals(65,height(pool,side));
        } finally {
            registry.prepareTagReload(new TagLoader.LoadResult<>(Registries.FLUID,old)).apply();
        }
    }
}
