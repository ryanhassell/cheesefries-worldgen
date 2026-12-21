package org.realisticworldgen.fabric.mob;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SalmonGravelTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Simulate the loaded data tag without changing built-in registry entries in the test JVM.
    private static BlockState riverGravel() {
        var gravels=TagKey.create(Registries.BLOCK,Identifier.fromNamespaceAndPath("realistic_worldgen","gravels"));
        return new BlockState(Blocks.ANDESITE,new Property<?>[0],new Comparable<?>[0]) {
            @Override public boolean is(TagKey<Block> key) {return key.equals(gravels);}
        };
    }

    private static LevelReader reach(BlockPos bed,BlockState substrate,BlockState... cover) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class<?>[]{LevelReader.class},
                (proxy,method,args)->{
                    if(method.getName().equals("hasChunkAt")) return true;
                    assertEquals("getBlockState",method.getName());
                    var at=(BlockPos)args[0];
                    if(at.equals(bed)) return substrate;
                    int i=at.getY()-bed.getY()-1;
                    return i>=0&&i<cover.length?cover[i]:Blocks.WATER.defaultBlockState();
                });
    }

    @Test void aNaturalRunRecognisesSourceRockGravelThroughShallowWater() {
        var bed=new BlockPos(15,84,7);
        for(var substrate:new BlockState[]{Blocks.GRAVEL.defaultBlockState(),riverGravel()}) {
            var level=reach(bed,substrate);
            for(int depth=1;depth<=3;depth++)
                assertEquals(bed,SalmonRunGoal.bedBelow(level,bed.above(depth)));
            assertNull(SalmonRunGoal.bedBelow(level,bed.above(4)));
        }
        for(var other:new Block[]{Blocks.ANDESITE,Blocks.SUSPICIOUS_GRAVEL,Blocks.MUD,Blocks.CLAY,Blocks.SAND})
            assertNull(SalmonRunGoal.bedBelow(reach(bed,other.defaultBlockState()),bed.above()));
    }

    @Test void salmonCanFindShallowGravelThroughSeagrass() {
        // SMALL 847: Redds.canCut accepted shale gravel here under seagrass and two water blocks.
        var bed=new BlockPos(-4382,99,4444);
        var lower=Blocks.TALL_SEAGRASS.defaultBlockState();
        var upper=lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.UPPER);
        for(var substrate:new BlockState[]{Blocks.GRAVEL.defaultBlockState(),riverGravel()}) {
            var shortGrass=reach(bed,substrate,Blocks.SEAGRASS.defaultBlockState());
            var tallGrass=reach(bed,substrate,lower,upper);
            for(int depth=1;depth<=3;depth++) {
                assertEquals(bed,SalmonRunGoal.bedBelow(shortGrass,bed.above(depth)));
                assertEquals(bed,SalmonRunGoal.bedBelow(tallGrass,bed.above(depth)));
            }
            assertNull(SalmonRunGoal.bedBelow(tallGrass,bed.above(4)));
        }
    }

    @Test void waterloggedStructuresAndGapsStillBlockTheProbe() {
        var bed=new BlockPos(-4382,99,4444);
        var slab=Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        assertTrue(slab.getFluidState().isSourceOfType(Fluids.WATER));
        for(var cover:new BlockState[]{slab,Blocks.AIR.defaultBlockState(),Blocks.KELP.defaultBlockState()})
            assertNull(SalmonRunGoal.bedBelow(reach(bed,riverGravel(),cover),bed.above(3)));
        assertNull(SalmonRunGoal.bedBelow(reach(bed,Blocks.MUD.defaultBlockState(),
                Blocks.SEAGRASS.defaultBlockState()),bed.above(3)));
    }
}
