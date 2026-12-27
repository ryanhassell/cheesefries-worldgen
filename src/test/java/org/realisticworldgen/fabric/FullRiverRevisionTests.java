package org.realisticworldgen.fabric;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverFlowState;
import static org.junit.jupiter.api.Assertions.*;

class FullRiverRevisionTests {
    private final Object key=new Object();
    private final Map<Object,Long> revisions=new HashMap<>(),ticks=new HashMap<>();
    private final Map<Object,Map<Long,Double>> scales=new HashMap<>();
    private final Map<Object,RiverFlowState> states=new HashMap<>();
    private final HashSet<Object> dirty=new HashSet<>();

    private RiverFlowState commit(long cursor,long now,double scale) {
        return SurfaceRiverSliceRoute.commitRouted(scales,revisions,ticks,states,dirty,key,47,cursor,now,
                Map.of(19L,scale),Map.of(19L,2*scale));
    }

    private boolean poll(long now) {
        return SurfaceRiverSliceRoute.pollPacketRevision(revisions,ticks,states,dirty,key,now);
    }

    @Test void twoClosedSlicesPublishBetweenCommitsWithoutRecopyingReachData() {
        assertEquals(1,commit(1200,1200,1).revision());
        var last=commit(2400,2400,4);
        assertEquals(1,last.revision());
        assertFalse(poll(2460));
        assertFalse(poll(2400));
        assertTrue(poll(2480));
        assertEquals(2L,revisions.get(key));
        assertEquals(2480L,ticks.get(key));
        assertSame(last,states.get(key));
        assertEquals(4.,scales.get(key).get(19L));
        assertFalse(poll(2480));
        assertFalse(poll(9999));
        assertNull(SurfaceRiverSliceRoute.pollRevision(revisions,ticks,states,dirty,key,9999));
    }

    @Test void commitOnDeadlineWinsAndSparseCanTakeOverWithoutAnEarlyBump() {
        commit(1200,1200,1);
        commit(2400,2400,4);
        assertEquals(2,commit(2420,2480,3).revision());
        assertFalse(poll(2480));
        commit(3600,3600,2);
        assertNull(SurfaceRiverSliceRoute.pollRevision(revisions,ticks,states,dirty,key,3740));
        var next=SurfaceRiverSliceRoute.pollRevision(revisions,ticks,states,dirty,key,3760);
        assertEquals(3,next.revision());
        assertEquals(3600,next.weatherTick());
        assertEquals(2.,next.scale(19));
        assertFalse(poll(6000));
    }

    @Test void missingLevelStateDoesNotCreateAnEpoch() {
        assertFalse(poll(9000));
        commit(1200,1200,1);
        commit(2400,2400,4);
        states.clear();
        assertFalse(poll(2480));
        assertEquals(1L,revisions.get(key));
    }

    @Test void fullOwnerChecksAfterHandoffEvenOnTicksWithoutACommit() throws Exception {
        try(var input=SurfaceFullSnowLifecycle.class.getResourceAsStream("SurfaceFullSnowLifecycle.class")) {
            var tick=ClassFile.of().parse(input.readAllBytes()).methods().stream()
                    .filter(m->m.methodName().equalsString("tick")).findFirst().orElseThrow();
            var calls=tick.code().orElseThrow().elementList().stream()
                    .filter(InvokeInstruction.class::isInstance).map(InvokeInstruction.class::cast)
                    .map(i->i.owner().asInternalName()+"."+i.name().stringValue()).toList();
            int handoff=calls.indexOf("org/realisticworldgen/fabric/SurfaceFullSnowSliceHandoff.tick");
            int poll=calls.indexOf("org/realisticworldgen/fabric/SurfaceRiverFlowService.pollFullRevision");
            assertTrue(handoff>=0&&poll>handoff);
        }
    }
}
