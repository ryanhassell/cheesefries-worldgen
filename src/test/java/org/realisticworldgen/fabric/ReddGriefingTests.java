package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReddGriefingTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void disabledRuleStopsDiggingBeforeAnyBedReadOrWrite() {
        var level=(LevelAccessor)Proxy.newProxyInstance(LevelAccessor.class.getClassLoader(),
                new Class<?>[]{LevelAccessor.class},(proxy,method,args)->{throw new AssertionError(method);});
        var rules=new GameRules(FeatureFlags.DEFAULT_FLAGS);
        rules.set(GameRules.MOB_GRIEFING,false,null);
        assertNull(Redds.cut(level,new BlockPos(15,70,-1),rules));
    }

    @Test void aRuleChangeOnTheSameReachAppliesToTheNextAttempt() {
        var bed=new BlockPos(-1,70,16);
        var reads=new AtomicInteger();
        var level=(LevelAccessor)Proxy.newProxyInstance(LevelAccessor.class.getClassLoader(),
                new Class<?>[]{LevelAccessor.class},(proxy,method,args)->{
                    assertEquals("getBlockState",method.getName());
                    assertEquals(bed,args[0]);
                    reads.incrementAndGet();
                    return Blocks.STONE.defaultBlockState();
                });
        var rules=new GameRules(FeatureFlags.DEFAULT_FLAGS);
        for(boolean enabled:new boolean[]{true,false,true}) {
            rules.set(GameRules.MOB_GRIEFING,enabled,null);
            assertNull(Redds.cut(level,bed,rules));
            assertEquals(enabled?1:0,reads.getAndSet(0));
        }
    }
}
