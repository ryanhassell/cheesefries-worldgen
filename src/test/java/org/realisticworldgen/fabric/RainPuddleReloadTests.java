package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RainPuddleReloadTests {
    private static final long KEY=BlockPos.asLong(-17,65,31);
    private static final long EXPIRY=9+RainPuddlePolicy.STALE_TICKS;

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void delayedCleanupCannotRenewExpiredWater() {
        var data=new RainPuddleSavedData();
        assertTrue(data.set(KEY,8,9));
        var owner=data.get(KEY);
        assertEquals(8,RainPuddleService.ownedDepth(owner,EXPIRY-1));
        assertFalse(RainPuddleService.removeOnLoad(true,owner,EXPIRY-1));
        assertEquals(0,RainPuddleService.retireExpiredUnloaded(data,EXPIRY,key->true));
        // Ice checks at :09 and evaporation checks at :11 can both precede queued reload cleanup.
        assertEquals(0,RainPuddleService.ownedDepth(owner,EXPIRY));
        assertEquals(0,RainPuddleService.ownedDepth(owner,EXPIRY+2));
        assertTrue(RainPuddleService.removeOnLoad(true,owner,EXPIRY+2));
        assertEquals(owner,data.get(KEY));
        assertEquals(1,RainPuddleService.retireExpiredUnloaded(data,EXPIRY+2,key->false));
        assertEquals(0,RainPuddleService.ownedDepth(data.get(KEY),EXPIRY+2));
    }

    @Test void manualWaterDoesNotBelongToEitherWeatherPass() {
        var water=Blocks.WATER.defaultBlockState();
        assertFalse(IceSheetService.unfrozenPuddle(water));
        assertFalse(RainPuddleService.owned(water,Blocks.SNOW));
        assertFalse(RainPuddleService.removeOnLoad(false,new RainPuddleSavedData.Entry(KEY,8,9),EXPIRY));
    }

    @Test void aDeletedOwnerIsNotANewPuddle() {
        var data=new RainPuddleSavedData();
        assertTrue(data.set(KEY,1,9));
        assertFalse(RainPuddleService.storeFeed(data,KEY,.01,11));
        assertEquals(9,data.get(KEY).lastUpdateTick());
        assertTrue(RainPuddleService.storeFeed(data,KEY,1.01,11));
        assertEquals(1.01,data.get(KEY).depthMm(),1e-6);
        assertTrue(data.forget(KEY));
        assertFalse(RainPuddleService.storeFeed(data,KEY,Math.nextDown(RainPuddlePolicy.GONE_MM),12));
        assertNull(data.get(KEY));
        assertTrue(RainPuddleService.storeFeed(data,KEY,RainPuddlePolicy.GONE_MM,12));
        assertNotNull(data.get(KEY));
    }
}
