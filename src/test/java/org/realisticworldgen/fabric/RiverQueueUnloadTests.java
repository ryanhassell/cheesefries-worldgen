package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverFlowChunk;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.RiverFlowField.*;

/** Worker off. Start just after the river eligibility check so no terrain model is needed. */
class RiverQueueUnloadTests {
    private static void request(Field field,int x,int z,boolean front) {
        field.loaded.add(pack(x,z));
        field.engine.enqueue(field,x,z,front);
    }

    @Test void unloadCancelsOnlyTheDepartingLevelsRequest() {
        Engine engine=new Engine(false);
        Field field=new Field(engine,null,1),other=new Field(engine,null,2);
        request(field,-2,-7,true);
        request(other,-2,-7,true);
        request(field,-2,7,false);
        field.onUnload(-2,-7);
        assertTrue(engine.contains(other,-2,-7));
        assertTrue(engine.contains(field,-2,7));
        assertFalse(engine.contains(field,-2,-7));
        assertEquals(2,engine.queued());
        request(field,-2,-7,false);
        assertTrue(engine.contains(field,-2,-7));
        assertEquals(3,engine.queued());
    }

    @Test void overflowCannotResurrectAnUnloadedJobThroughPhysicsReads() {
        Engine engine=new Engine(false);
        Field field=new Field(engine,null,1);
        field.setPlayers(new long[]{pack(0,0)});
        int far=QUEUE_CAP+1;
        request(field,far,0,false);
        field.onUnload(far,0);
        for(int x=0;x<QUEUE_CAP;x++)request(field,x,0,false);
        assertEquals(QUEUE_CAP,engine.queued());
        assertFalse(engine.contains(field,far,0));
        assertNull(field.get(far,0));
        assertFalse(engine.contains(field,far,0),"physics resurrected the unloaded job");
        assertTrue(engine.contains(field,QUEUE_CAP-1,0));
        assertTrue(field.dropped.isEmpty());
    }

    @Test void latePriorityRetryCannotUndoUnload() {
        Engine engine=new Engine(false);
        Field field=new Field(engine,null,1);
        field.loaded.add(pack(-4,8));
        field.onUnload(-4,8);
        engine.enqueue(field,-4,8,true);
        assertEquals(0,engine.queued());
    }

    @Test void aStillLoadedEvictionCanRetryAndCloseClearsTheQueue() {
        Engine engine=new Engine(false);
        Field field=new Field(engine,null,1);
        field.setPlayers(new long[]{pack(0,0)});
        for(int x=0;x<=QUEUE_CAP;x++)request(field,x,0,false);
        assertTrue(field.dropped.contains(pack(QUEUE_CAP,0)));
        assertNull(field.get(QUEUE_CAP,0));
        assertTrue(engine.contains(field,QUEUE_CAP,0));
        assertEquals(QUEUE_CAP,engine.queued());
        field.close();
        assertEquals(0,engine.queued());
        assertTrue(field.dropped.isEmpty());
    }

    @Test void completedAndInFlightResultsSurviveInTheReturnCache() {
        Engine engine=new Engine(false);
        Field field=new Field(engine,null,1);
        for(int z=0;z<=1;z++) {
            var result=RiverFlowChunk.empty(-1,z,1);
            field.loaded.add(pack(-1,z));
            if(z==0)field.accept(-1,z,result,10);
            field.onUnload(-1,z);
            if(z==1)field.accept(-1,z,result,10);
            assertNull(field.get(-1,z));
            assertEquals(1,field.lruSize());
            field.onLoad(-1,z);
            assertSame(result,field.get(-1,z));
            assertEquals(0,field.lruSize());
            assertEquals(0,engine.queued());
        }
    }
}
