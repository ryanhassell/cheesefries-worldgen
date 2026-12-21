package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.EruptionWrites.*;
import static org.realisticworldgen.fabric.EruptionWrites.Channel.WRITE;
import static org.realisticworldgen.fabric.EruptionWrites.Verdict.*;

class EruptionChunkLifecycleTests {
    // Bomb at (-1,64,-1). The build across x=0 is in another chunk.
    private static final class Ground implements World {
        int buildX;
        boolean tagged, missingOuter;
        int scans;
        @Override public boolean loaded(int cx,int cz) {return !(missingOuter&&cx==1&&cz==-1);}
        @Override public boolean ticking(int cx,int cz) {return true;}
        @Override public long inhabited(int cx,int cz) {
            assertTrue(loaded(cx,cz),"unloaded inhabited-time read");
            return 0;
        }
        @Override public Occupant occupant(int x,int y,int z) {
            return playerBuilt(x,y,z)?Occupant.PLAYER_BUILT:Occupant.FREE;
        }
        @Override public boolean playerBuilt(int x,int y,int z) {
            return tagged&&x==buildX&&y==64&&z==-1;
        }
        @Override public void scanBuilt(int cx,int cz,CellSink sink) {
            assertTrue(loaded(cx,cz),"unloaded mask scan");
            scans++;
            if(tagged&&cx==(buildX>>4)&&cz==-1)sink.accept(buildX,64,-1);
        }
        @Override public boolean flammable(int x,int y,int z) {return false;}
        @Override public boolean ownedLava(int x,int y,int z) {return false;}
        @Override public int minY() {return -64;}
        @Override public int maxY() {return 319;}
    }

    private static EruptionWrites prime(Ground ground) {
        var policy=new EruptionWrites(ground);
        policy.sync(100,Gates.defaults());
        assertEquals(OK,policy.claim(WRITE,-1,64,-1));
        return policy;
    }

    @Test void outerNeighbourUnloadInvalidatesSameTickPermission() {
        var ground=new Ground();
        var policy=prime(ground);
        ground.missingOuter=true;
        policy.chunkUnloaded(1,-1);
        assertEquals(UNKNOWN_NEIGHBOUR,policy.claim(WRITE,-1,64,-1));
        assertEquals(1,policy.spentThisTick());
        ground.missingOuter=false;
        policy.sync(101,Gates.defaults());
        assertEquals(OK,policy.check(WRITE,-1,64,-1));
    }

    @Test void replacementChunkHasItsOwnProtectionBeforeTheNextSweep() {
        var ground=new Ground();
        var policy=prime(ground);
        int scans=ground.scans;
        policy.chunkUnloaded(0,-1);
        // Loaded section data arrives without setBlockState calls.
        ground.tagged=true;
        policy.sync(101,Gates.defaults());
        assertEquals(DENY_BOX,policy.claim(WRITE,-1,64,-1));
        assertEquals(scans+1,ground.scans);
        assertEquals(0,policy.spentThisTick());
    }

    @Test void reloadProtectsNewlyTaggedNeighboursWithoutResettingTheBudget() {
        var ground=new Ground();
        var policy=prime(ground);
        ground.tagged=true;
        policy.builtTagsChanged();
        assertEquals(DENY_BOX,policy.claim(WRITE,-1,64,-1));
        assertEquals(1,policy.spentThisTick());
        ground.tagged=false;
        policy.builtTagsChanged();
        assertEquals(OK,policy.claim(WRITE,-1,64,-1));
        assertEquals(2,policy.spentThisTick());
    }

    @Test void reloadAlsoProtectsTheWiderFireRadius() {
        var ground=new Ground();
        ground.buildX=12;
        var policy=prime(ground);
        assertEquals(OK,policy.checkFire(-1,64,-1));
        ground.tagged=true;
        policy.builtTagsChanged();
        assertEquals(OK,policy.check(WRITE,-1,64,-1));
        assertEquals(BUILD_NEAR_FIRE,policy.checkFire(-1,64,-1));
    }

    @Test void ordinaryEditsKeepTheExistingFastPath() {
        var ground=new Ground();
        var policy=prime(ground);
        int scans=ground.scans;
        ground.tagged=true;
        policy.builtPlaced(0,64,-1);
        assertEquals(DENY_BOX,policy.check(WRITE,-1,64,-1));
        ground.tagged=false;
        assertEquals(OK,policy.check(WRITE,-1,64,-1));
        assertEquals(scans,ground.scans);
    }

    @Test void invalidationDoesNotRefundAnExhaustedBudgetOrScanDistantChunks() {
        var ground=new Ground();
        var policy=prime(ground);
        int scans=ground.scans;
        policy.chunkUnloaded(25,-99);
        policy.builtTagsChanged();
        policy.sync(100,new Gates(true,true,1,true));
        assertEquals(BUDGET_SPENT,policy.claim(WRITE,-1,64,-1));
        assertEquals(scans,ground.scans);
    }
}
