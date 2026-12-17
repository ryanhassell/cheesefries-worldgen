package org.realisticworldgen.fabric;

import com.mojang.serialization.JsonOps;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CaveRiverFloodJournal;
import org.realisticworldgen.planet.CaveRiverFloodRuntime;
import org.realisticworldgen.planet.CaveRiverFloodState;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverFloodSavedDataTests {
    @Test void codecRoundTripPreservesSchemaWeatherCoverageAndReachState() {
        var data=new CaveRiverFloodSavedData();
        var journal=new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(0,80,0),
                new CaveRiverFloodJournal.Run(80,160,750)));
        var dry=new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(0,160,0)));
        data.setRuntimeState(new CaveRiverFloodRuntime.Persisted(Map.of(2,journal,3,dry),Map.of(
                9L,new CaveRiverFloodState.ReachState(12.5,160),-4L,new CaveRiverFloodState.ReachState(0,120))));
        var encoded=CaveRiverFloodSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow();
        var restored=CaveRiverFloodSavedData.CODEC.parse(JsonOps.INSTANCE,encoded).getOrThrow();
        assertEquals(data.runtimeState(),restored.runtimeState());
    }

    @Test void codecRejectsUnknownSchemaDuplicateIdsAndInvalidState() {
        var duplicate=com.google.gson.JsonParser.parseString("""
                {"schema":2,"weather":[],"reaches":[
                  {"id":2,"storage":1.0,"last_tick":40},
                  {"id":2,"storage":2.0,"last_tick":80}]}
                """);
        assertTrue(CaveRiverFloodSavedData.CODEC.parse(JsonOps.INSTANCE,duplicate).error().isPresent());
        var unknown=com.google.gson.JsonParser.parseString("{\"schema\":1,\"weather\":[],\"reaches\":[]}");
        assertTrue(CaveRiverFloodSavedData.CODEC.parse(JsonOps.INSTANCE,unknown).error().isPresent());
        String valid="""
                {"head":5,"runs":[{"start_tick":0,"end_tick":40,"rain_q":500}]}
                """;
        for(String bad:List.of(valid+","+valid,valid.replace("500","1001"),valid.replace(":5,",":-1,"))) {
            var corrupt=com.google.gson.JsonParser.parseString("""
                    {"schema":2,"weather":[%s],"reaches":[]}
                    """.formatted(bad));
            assertTrue(CaveRiverFloodSavedData.CODEC.parse(JsonOps.INSTANCE,corrupt).error().isPresent());
        }
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodState.ReachState(Double.NaN,40));
        assertThrows(IllegalArgumentException.class,()->new CaveRiverFloodState.ReachState(1,41));
    }

    @Test void nbtCodecRoundTripMatchesTheActualSavedDataRepresentation() {
        var data=new CaveRiverFloodSavedData();
        var journal=new CaveRiverFloodJournal.Journal(List.of(
                new CaveRiverFloodJournal.Run(400,520,700),
                new CaveRiverFloodJournal.Run(520,600,0)));
        data.setRuntimeState(new CaveRiverFloodRuntime.Persisted(Map.of(5,journal),Map.of(
                81L,new CaveRiverFloodState.ReachState(7.25,600))));
        var tag=CaveRiverFloodSavedData.CODEC.encodeStart(NbtOps.INSTANCE,data).getOrThrow();
        var restored=CaveRiverFloodSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        assertEquals(data.runtimeState(),restored.runtimeState());
    }

    @Test void runtimeHandoffReplacesJournalAndReachStatesAsOnePayload() {
        var data=new CaveRiverFloodSavedData();
        var journal=new CaveRiverFloodJournal.Journal(List.of(new CaveRiverFloodJournal.Run(200,280,500)));
        var runtime=new CaveRiverFloodRuntime.Persisted(Map.of(5,journal),Map.of(
                12L,new CaveRiverFloodState.ReachState(3.5,240),
                -7L,new CaveRiverFloodState.ReachState(0,200)));
        data.setRuntimeState(runtime);
        assertEquals(runtime,data.runtimeState());
        assertEquals(2,data.runtimeState().reaches().size());
        assertEquals(3.5,data.runtimeState().reaches().get(12L).storage());
    }
}
