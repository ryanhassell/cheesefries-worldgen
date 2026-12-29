package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.PlanetChunkGenerator.ShoreBeds;
import static org.junit.jupiter.api.Assertions.*;

class SodaInletCodecTests {
    @Test void absentInletSettingKeepsOldLakeBedsIndependentlyOfRaisedShores() {
        var codec=ShoreBeds.CODEC.codec();
        for(int raised=-1;raised<=1;raised++) for(int inlet=-1;inlet<=1;inlet++) {
            var json=new JsonObject();
            if(raised>=0) json.addProperty("raised_shores",raised==1);
            if(inlet>=0) json.addProperty("soda_inlet_beds",inlet==1);
            var beds=codec.parse(JsonOps.INSTANCE,json).getOrThrow();
            assertEquals(new ShoreBeds(raised==1,inlet==1),beds);
            var saved=codec.encodeStart(JsonOps.INSTANCE,beds).getOrThrow().getAsJsonObject();
            assertEquals(raised==1,saved.has("raised_shores"));
            assertEquals(inlet==1,saved.has("soda_inlet_beds"));
            assertEquals(beds,codec.parse(JsonOps.INSTANCE,saved).getOrThrow());
        }
    }
}
