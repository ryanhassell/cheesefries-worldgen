package org.realisticworldgen.fabric;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CaveRiverBackwaterOwnership;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.*;
import net.minecraft.nbt.NbtOps;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary;
import org.realisticworldgen.planet.CaveRiverBackwaterState;
import org.realisticworldgen.planet.CaveRiverStages;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class CaveRiverBackwaterSavedDataTests {
    private static final CaveRiverStages.Cell GENERATED=new CaveRiverStages.Cell(32,65,-17);
    private static final CaveRiverStages.Cell MODIFIED=new CaveRiverStages.Cell(33,65,-17);

    private static CaveRiverStages.Body body() {
        return new CaveRiverStages.Body(7,9,9,12,1,0,0,1,
                List.of(new CaveRiverStages.Stage(65,List.of(GENERATED,MODIFIED),1)),Set.of());
    }
    private static CaveRiverBackwaterSavedData populated() {
        var body=body();var authority=new CaveRiverBackwaterState.Authority(99,body.id(),
                CaveRiverBackwaterState.geometryFingerprint(body),123);
        var reservoir=new CaveRiverBackwaterState.State(authority,40,1,2,.5,.5);
        var ownership=new CaveRiverBackwaterOwnership.Snapshot(authority,Set.of(GENERATED),Set.of(MODIFIED));
        var data=new CaveRiverBackwaterSavedData();
        data.put(new CaveRiverBackwaterRuntimeBoundary.Runtime(reservoir,ownership));
        return data;
    }

    @Test void exactBodyAndOwnershipSurviveCodecRoundTrip() {
        var source=populated();var json=CaveRiverBackwaterSavedData.CODEC.encodeStart(JsonOps.INSTANCE,source).getOrThrow();
        var decoded=CaveRiverBackwaterSavedData.CODEC.parse(JsonOps.INSTANCE,json).getOrThrow();
        assertEquals(1,decoded.bodyCount());
        var saved=decoded.get(7);assertNotNull(saved);
        var authority=new CaveRiverBackwaterState.Authority(99,7,CaveRiverBackwaterState.geometryFingerprint(body()),123);
        var live=CaveRiverBackwaterRuntimeBoundary.restore(body(),authority,saved);
        assertEquals(40,live.reservoir().tick());
        assertEquals(1,live.reservoir().storage());
        assertEquals(Set.of(GENERATED),live.ownership().generated());
        assertEquals(Set.of(MODIFIED),live.ownership().playerModified());
        assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterRuntimeBoundary.restore(body(),
                new CaveRiverBackwaterState.Authority(100,7,authority.geometryFingerprint(),123),saved));
    }

    @Test void duplicateBodyAndOwnedCellAreRejected() {
        var json=CaveRiverBackwaterSavedData.CODEC.encodeStart(JsonOps.INSTANCE,populated()).getOrThrow().getAsJsonObject();
        var first=json.getAsJsonArray("bodies").get(0).getAsJsonObject();
        json.getAsJsonArray("bodies").add(first.deepCopy());
        assertTrue(CaveRiverBackwaterSavedData.CODEC.parse(JsonOps.INSTANCE,json).error().isPresent());
        json.getAsJsonArray("bodies").remove(1);
        first.getAsJsonArray("modified").add(first.getAsJsonArray("generated").get(0).deepCopy());
        assertTrue(CaveRiverBackwaterSavedData.CODEC.parse(JsonOps.INSTANCE,json).error().isPresent());
    }

    private static final CaveRiverStages.Cell FLOW=new CaveRiverStages.Cell(32,65,-18);
    private static final CaveRiverStages.Cell EXTERNAL=new CaveRiverStages.Cell(32,64,-18);
    private static final Graph GRAPH=new Graph(Set.of(GENERATED),List.of(
            new Edge(GENERATED,FLOW),new Edge(FLOW,EXTERNAL)));

    private static CaveRiverBackwaterSavedData flowing() {
        var previous=populated().get(7);
        var a=previous.flow().snapshot().authority();
        var runtime=CaveRiverBackwaterRuntimeBoundary.restore(body(),a,previous);
        var snapshot=new Snapshot(a,Set.of(FLOW),Set.of(EXTERNAL));
        var data=new CaveRiverBackwaterSavedData();
        data.put(new CaveRiverBackwaterRuntimeBoundary.Runtime(runtime.reservoir(),runtime.ownership(),
                Ledger.bind(body(),GRAPH,snapshot)));
        return data;
    }

    @Test void editsBeforeGeometryArrivesSurviveASecondSaveAndReleaseBothKindsOfWater() {
        var data=flowing();
        assertEquals(List.of(7L),data.wetBodies());
        var index=new org.realisticworldgen.planet.CaveRiverBackwaterMutationIndex();
        var original=data.get(7);
        try(var guard=new CaveRiverBackwaterRecovery(data,7,index::watch)) {
            assertEquals(2,index.watchedCells());
            assertTrue(guard.source(GENERATED));
            assertTrue(guard.flowing(FLOW));
            assertFalse(guard.spread(GENERATED,FLOW,1));
            index.changed(MODIFIED);
            assertSame(original,data.get(7));
            index.changed(GENERATED);
            assertFalse(guard.source(GENERATED));
            assertEquals(List.of(7L),data.wetBodies());
            index.changed(FLOW);
            index.changed(FLOW);
            assertFalse(guard.flowing(FLOW));
            assertTrue(data.wetBodies().isEmpty());
        }
        assertEquals(0,index.watchedCells());
        var tag=CaveRiverBackwaterSavedData.CODEC.encodeStart(NbtOps.INSTANCE,data).getOrThrow();
        var decoded=CaveRiverBackwaterSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        var restored=decoded.get(7);
        assertEquals(original.reservoir(),restored.reservoir());
        var live=CaveRiverBackwaterRuntimeBoundary.restore(body(),restored.flow().snapshot().authority(),restored,GRAPH);
        assertEquals(Set.of(GENERATED,MODIFIED),live.ownership().playerModified());
        assertEquals(Set.of(FLOW,EXTERNAL),live.flow().snapshot().externalTombstones());
    }

    @Test void afterReloadRecessionRemovesOnlyTrackedFlowAndKeepsPlayerEdits() {
        var tag=CaveRiverBackwaterSavedData.CODEC.encodeStart(NbtOps.INSTANCE,flowing()).getOrThrow();
        var decoded=CaveRiverBackwaterSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        var saved=decoded.get(7);
        var a=saved.flow().snapshot().authority();
        var restored=CaveRiverBackwaterRuntimeBoundary.restore(body(),a,saved,GRAPH);
        var edited=CaveRiverBackwaterRuntimeBoundary.playerModified(body(),restored,GENERATED);
        assertEquals(restored.flow(),edited.flow());
        long chunk=(2L<<32)^(-2L&0xffffffffL);
        var plan=CaveRiverBackwaterFlowOwnership.recede(body(),GRAPH,edited.flow().snapshot(),Set.of(),
                Set.of(chunk),java.util.Map.of(FLOW,Observed.FLOWING_WATER,EXTERNAL,Observed.FLOWING_WATER));
        assertEquals(List.of(new Action(Operation.REMOVE_OWNED_FLOW,FLOW)),plan.actions());
        assertEquals(Set.of(EXTERNAL),plan.next().externalTombstones());
        assertTrue(plan.next().generatedFlow().isEmpty());
        assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterRuntimeBoundary.restore(body(),a,saved));
        var changed=new Graph(Set.of(GENERATED),List.of(new Edge(GENERATED,FLOW),new Edge(FLOW,EXTERNAL),
                new Edge(EXTERNAL,new CaveRiverStages.Cell(32,63,-18))));
        assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterRuntimeBoundary.restore(body(),a,saved,changed));
    }

    @Test void incompleteDuplicatedAndOverlappingPayloadsFailAsAUnit() {
        var data=flowing();
        var json=CaveRiverBackwaterSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow().getAsJsonObject();
        for(String field:List.of("reservoir","generated","modified","flow_graph","flowing","external")) {
            var incomplete=json.deepCopy();
            incomplete.getAsJsonArray("bodies").get(0).getAsJsonObject().remove(field);
            assertTrue(CaveRiverBackwaterSavedData.CODEC.parse(JsonOps.INSTANCE,incomplete).error().isPresent(),field);
        }
        for(String target:List.of("generated","modified","flowing","external")) {
            var invalid=json.deepCopy();
            var first=invalid.getAsJsonArray("bodies").get(0).getAsJsonObject();
            first.getAsJsonArray(target).add(first.getAsJsonArray("flowing").get(0).deepCopy());
            assertTrue(CaveRiverBackwaterSavedData.CODEC.parse(JsonOps.INSTANCE,invalid).error().isPresent());
        }
        var before=data.get(7);
        var sourceOnly=populated().get(7);
        assertThrows(IllegalArgumentException.class,()->data.put(CaveRiverBackwaterRuntimeBoundary.restore(
                body(),before.flow().snapshot().authority(),sourceOnly)));
        assertSame(before,data.get(7));
    }
}
