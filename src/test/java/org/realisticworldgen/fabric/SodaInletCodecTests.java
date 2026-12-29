package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.PlanetChunkGenerator.ShoreBeds;
import org.realisticworldgen.planet.PlanetConfig;
import static org.junit.jupiter.api.Assertions.*;

class SodaInletCodecTests {
    @Test void onlyNewPlanetEditsLeavingASupportedGridDropTheOptIn() {
        var small=PlanetConfig.Size.SMALL.config();
        var medium=PlanetConfig.Size.MEDIUM.config();
        var large=PlanetConfig.Size.LARGE.config();
        var huge=PlanetConfig.Size.VERY_LARGE.config();
        var mixed=new PlanetConfig(small.side(),medium.resolution(),32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var custom=new PlanetConfig(small.side()+16,small.resolution(),32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var relief=new PlanetConfig(small.side(),small.resolution(),32,.70,.85,.45,63,PlanetConfig.Topology.BOUNDED,true);
        for(boolean raised:new boolean[]{false,true}) {
            var on=new ShoreBeds(raised,true);
            var off=new ShoreBeds(raised,false);
            for(var source:new PlanetConfig[]{small,medium,relief}) {
                for(var target:new PlanetConfig[]{large,huge,mixed,custom}) {
                    assertEquals(off,on.forCreation(source,target));
                    assertEquals(off,off.forCreation(source,target));
                    assertEquals(off,off.forCreation(target,source));
                    assertEquals(on,on.forCreation(target,target));
                }
                assertEquals(on,on.forCreation(source,small));
                assertEquals(on,on.forCreation(source,medium));
                assertEquals(on,on.forCreation(source,relief));
                assertEquals(off,off.forCreation(source,medium));
            }
        }
    }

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
