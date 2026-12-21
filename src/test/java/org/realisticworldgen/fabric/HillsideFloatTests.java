package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class HillsideFloatTests {
    @Test void aHarvestOpensFieldNotesEvenWhenAllPiecesGiveMatrix() throws IOException {
        var folder=Path.of("src/main/resources/data/realistic_worldgen/advancement/prospecting");
        for(String name:new String[]{"root","float"}) {
            var note=JsonParser.parseString(Files.readString(folder.resolve(name+".json"))).getAsJsonObject();
            var criterion=note.getAsJsonObject("criteria").getAsJsonObject("collected_float");
            assertEquals("minecraft:impossible",criterion.get("trigger").getAsString());
            assertFalse(note.getAsJsonObject("display").get("show_toast").getAsBoolean());
            if(name.equals("root")) {
                assertEquals(1,note.getAsJsonArray("requirements").size());
                assertEquals(2,note.getAsJsonArray("requirements").get(0).getAsJsonArray().size());
            }
        }
    }

    @Test void noLevelUphillOrNeighbourLandings() {
        var sizes=new HashSet<Integer>();
        int shed=0;
        for(int n=0;n<4096;n++) {
            int i=n%256;
            long draw=HillsideFloat.draw(847,n-2048,9);
            if(HillsideFloat.sheds(draw)) shed++;
            assertNull(HillsideFloat.fall(i,draw,k->70));
            assertNull(HillsideFloat.fall(i,draw,k->k==i?60:70));
            var landing=HillsideFloat.fall(i,draw,k->{
                assertTrue(k>=0&&k<256);
                return 80-(k&15);
            });
            if((i&15)==15) {assertNull(landing);continue;}
            int dist=(landing.index()&15)-(i&15);
            assertTrue(dist>=1&&dist<=9);
            assertTrue(Math.abs((landing.index()>>4)-(i>>4))<=dist);
            assertEquals(4-(dist-1)*4/9,landing.pieces());
            assertEquals(landing,HillsideFloat.fall(i,draw,k->80-(k&15)));
            sizes.add(landing.pieces());
        }
        assertEquals(Set.of(1,2,3,4),sizes);
        assertTrue(shed>280&&shed<405);
    }

    @Test void distinctLootRollsForTheVisiblePiecesAndNoBlockItem() throws IOException {
        var res=Path.of("src/main/resources");
        var assets=res.resolve("assets/realistic_worldgen");
        var rawWeights=Map.ofEntries(
                Map.entry(Ore.IRON,10),Map.entry(Ore.COPPER,10),Map.entry(Ore.GOLD,5),Map.entry(Ore.SILVER,5),
                Map.entry(Ore.TIN,10),Map.entry(Ore.LEAD,10),Map.entry(Ore.ZINC,10),Map.entry(Ore.PLATINUM,3),
                Map.entry(Ore.URANIUM,5),Map.entry(Ore.RUBY,2),Map.entry(Ore.GARNET,5),Map.entry(Ore.SAPPHIRE,2),
                Map.entry(Ore.LAPIS,10),Map.entry(Ore.JADE,2),Map.entry(Ore.EMERALD,1));
        var models=new HashSet<String>();
        for(var ore:Ore.values()) {
            assertEquals(rawWeights.containsKey(ore),HillsideFloat.carries(ore));
            if(!HillsideFloat.carries(ore)) continue;
            String name="ore_float_"+ore.id();
            assertFalse(Files.exists(assets.resolve("items/"+name+".json")));
            var states=JsonParser.parseString(Files.readString(assets.resolve("blockstates/"+name+".json")))
                    .getAsJsonObject().getAsJsonObject("variants");
            var table=res.resolve("data/realistic_worldgen/loot_table/blocks/"+name+".json");
            var pools=JsonParser.parseString(Files.readString(table)).getAsJsonObject().getAsJsonArray("pools");
            assertEquals(4,pools.size());
            for(int i=1;i<=4;i++) {
                var pool=pools.get(i-1).getAsJsonObject();
                assertEquals(i,pool.get("rolls").getAsInt());
                var condition=pool.getAsJsonObject("condition");
                assertEquals("minecraft:match_block",condition.get("type").getAsString());
                assertEquals("realistic_worldgen:"+name,condition.get("blocks").getAsString());
                assertEquals(i,condition.getAsJsonObject("state").get("pieces").getAsInt());
                int sum=0;
                var entries=pool.getAsJsonArray("entries");
                for(var entry:entries) {
                    var item=entry.getAsJsonObject();
                    assertEquals("minecraft:item",item.get("type").getAsString());
                    assertFalse(item.get("name").getAsString().contains("ore_float_"));
                    sum+=item.get("weight").getAsInt();
                }
                assertEquals(100,sum);
                assertEquals(rawWeights.get(ore),entries.get(1).getAsJsonObject().get("weight").getAsInt());
                assertTrue(entries.get(1).getAsJsonObject().get("name").getAsString().contains(ore.id()));
                var variants=states.getAsJsonArray("pieces="+i);
                assertEquals(ore==Ore.IRON||ore==Ore.COPPER?8:4,variants.size());
                for(var variant:variants) {
                    var path=variant.getAsJsonObject().get("model").getAsString().split(":")[1];
                    assertTrue(path.endsWith("_"+i));
                    if(!models.add(path)) continue;
                    var model=JsonParser.parseString(Files.readString(assets.resolve("models/"+path+".json"))).getAsJsonObject();
                    var tile=model.getAsJsonObject("textures").get("all").getAsString().split(":")[1];
                    assertTrue(Files.isRegularFile(assets.resolve("textures/"+tile+".png")));
                    // ORES-ORDER records the final NO-28c picks. Four of the six have a raised cap.
                    double height=0;
                    for(var box:model.getAsJsonArray("elements"))
                        height=Math.max(height,box.getAsJsonObject().getAsJsonArray("to").get(1).getAsDouble());
                    assertEquals(tile.endsWith("gem_c")||tile.endsWith("metal_b")?2:3,height);
                }
            }
        }
        assertEquals(24,models.size());
    }
}
