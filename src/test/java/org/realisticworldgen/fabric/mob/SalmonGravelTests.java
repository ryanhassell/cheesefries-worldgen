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
import net.minecraft.world.level.block.state.properties.Property;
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

    private static LevelReader reach(BlockPos bed,BlockState substrate) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class<?>[]{LevelReader.class},
                (proxy,method,args)->{
                    if(method.getName().equals("hasChunkAt")) return true;
                    assertEquals("getBlockState",method.getName());
                    var at=(BlockPos)args[0];
                    return at.equals(bed)?substrate:Blocks.WATER.defaultBlockState();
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
}
