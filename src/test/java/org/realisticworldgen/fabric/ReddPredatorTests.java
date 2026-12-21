package org.realisticworldgen.fabric;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.gamerules.GameRules;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReddPredatorTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final BlockPos BANK=new BlockPos(15,71,11);

    @Test void theCurrentRuleProtectsExistingEggsBeforeAnyRiverQuery() {
        var rules=new GameRules(FeatureFlags.DEFAULT_FLAGS);
        var queries=new AtomicInteger();
        var attacks=new AtomicInteger();
        for(boolean enabled:new boolean[]{false,true,false}) {
            rules.set(GameRules.MOB_GRIEFING,enabled,null);
            var result=Redds.rob(rules,BANK,Redds.ROB_REACH,()->queries.incrementAndGet()>0,
                    p->{assertTrue(enabled);return true;},BANK.below()::equals,
                    p->{attacks.incrementAndGet();return true;});
            assertEquals(enabled?BANK.below():null,result);
            assertEquals(enabled?1:0,queries.getAndSet(0));
            assertEquals(enabled?1:0,attacks.getAndSet(0));
        }
    }

    @Test void theNearestLoadedMoundMustActuallyBeTaken() {
        var rules=new GameRules(FeatureFlags.DEFAULT_FLAGS);
        rules.set(GameRules.MOB_GRIEFING,true,null);
        for(int edge:new int[]{-1,15}) {
            var bank=new BlockPos(edge,71,11);
            var near=bank.west().below();
            var far=bank.west(2).below();
            for(boolean accepted:new boolean[]{false,true}) {
                var attempts=new AtomicInteger();
                var found=Redds.rob(rules,bank,Redds.ROB_REACH,()->true,p->p.getX()<=edge,p->{
                    assertTrue(p.getX()<=edge);
                    assertTrue(p.distSqr(bank)<Redds.ROB_REACH*Redds.ROB_REACH);
                    return near.equals(p)||far.equals(p);
                },p->{
                    assertEquals(near,p);
                    attempts.incrementAndGet();
                    return accepted;
                });
                assertEquals(1,attempts.get());
                assertEquals(accepted?near:null,found);
            }
        }
    }

    @Test void noReadOffRunAndNoRewardForAnEmptyBed() {
        var rules=new GameRules(FeatureFlags.DEFAULT_FLAGS);
        rules.set(GameRules.MOB_GRIEFING,true,null);
        assertNull(Redds.rob(rules,BANK,Redds.ROB_REACH,()->false,p->fail(),p->fail(),p->fail()));
        assertNull(Redds.rob(rules,BANK,Redds.ROB_REACH,()->true,p->true,p->false,p->fail()));
    }
}
