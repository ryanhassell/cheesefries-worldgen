package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IndicatorFlowerPresentationTests {
    private static final Path RES=Path.of("src/main/resources");
    private static final Path ASSETS=RES.resolve("assets/realistic_worldgen");
    private static final Path DATA=RES.resolve("data/realistic_worldgen");
    private static final String MOD="realistic_worldgen:";
    // The historical paths must survive a rename. A flower is a clue, never a raw mineral.
    private static final Map<String,String> NAMES=Map.of("copper_flower","Rose Campion",
            "zinc_violet","Yellow Violet","serpentine_alyssum","Tufted Alyssum","milkvetch","Milkvetch");

    private static JsonObject json(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    @Test void ordinaryNamesAndHintsKeepTheDiscoveryOpen() throws IOException {
        var lang=json(ASSETS.resolve("lang/en_us.json"));
        var giveaway=Pattern.compile("(?i)\\b(copper|zinc|lead|serpentine|serpentinite|jade|platinum|uranium|metal|ore)\\b");
        var oldName=Pattern.compile("(?i)\\b(copper[ _-]+flowers?|zinc[ _-]+violets?|serpentine[ _-]+alyssums?)\\b");
        // Inspect translated values, never the stable keys. Notes can explain a mineral association.
        for(var entry:lang.entrySet())
            assertFalse(oldName.matcher(entry.getValue().getAsString()).find(),entry.getKey());
        for(var plant:NAMES.entrySet()) {
            String id=plant.getKey(),name=plant.getValue();
            assertEquals(name,lang.get("block.realistic_worldgen."+id).getAsString());
            assertEquals("Potted "+name,lang.get("block.realistic_worldgen.potted_"+id).getAsString());
            String hint=lang.get("tooltip.realistic_worldgen.prospect."+id).getAsString();
            assertTrue(hint.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT)),id);
            assertFalse(giveaway.matcher(hint).find(),hint);
            assertNull(SampleCatalog.family(Identifier.parse(MOD+id)),id);
            var display=json(DATA.resolve("advancement/prospecting/"+id+".json")).getAsJsonObject("display");
            assertEquals(name,lang.get(display.getAsJsonObject("title").get("translate").getAsString()).getAsString());
            assertEquals(MOD+id,display.getAsJsonObject("icon").get("id").getAsString());
        }
    }

    @Test void mineralNotesStayPrivateUntilPickupOrLensObservation() throws IOException {
        for(String id:NAMES.keySet()) {
            var note=json(DATA.resolve("advancement/prospecting/"+id+".json"));
            // Otherwise even an unrelated first find such as a pan reveals all four answers.
            var display=note.getAsJsonObject("display");
            assertTrue(display.has("hidden") && display.get("hidden").getAsBoolean(),id);
            var criteria=note.getAsJsonObject("criteria");
            var sample=criteria.getAsJsonObject("sample");
            assertEquals("minecraft:inventory_changed",sample.get("trigger").getAsString());
            var items=sample.getAsJsonObject("conditions").getAsJsonArray("items");
            assertEquals(1,items.size());
            assertEquals(MOD+id,items.get(0).getAsJsonObject().getAsJsonArray("items").getAsString());
            assertEquals("minecraft:impossible",criteria.getAsJsonObject("observed_with_lens").get("trigger").getAsString());
            var groups=note.getAsJsonArray("requirements");
            assertEquals(1,groups.size());
            var alternatives=new HashSet<String>();
            for(var key:groups.get(0).getAsJsonArray())alternatives.add(key.getAsString());
            assertEquals(Set.of("sample","observed_with_lens"),alternatives);
        }
    }

    @Test void inventoryAndPotUseTheSameSpecimensAsTheWildPlant() throws IOException {
        var artwork=new HashSet<java.util.List<Integer>>();
        for(String id:NAMES.keySet()) {
            var icon=json(ASSETS.resolve("items/"+id+".json")).getAsJsonObject("model");
            assertEquals(MOD+"item/"+id,icon.get("model").getAsString());
            var item=json(ASSETS.resolve("models/item/"+id+".json"));
            assertEquals(MOD+"block/"+id+"_a",item.getAsJsonObject("textures").get("layer0").getAsString());
            for(String prefix:Set.of("","potted_")) {
                String path=prefix+id;
                var variants=json(ASSETS.resolve("blockstates/"+path+".json")).getAsJsonObject("variants").getAsJsonArray("");
                var names=new HashSet<String>();
                for(var variant:variants)names.add(variant.getAsJsonObject().get("model").getAsString());
                assertEquals(Set.of(MOD+"block/"+path+"_a",MOD+"block/"+path+"_b"),names);
                for(String suffix:Set.of("_a","_b")) {
                    var model=json(ASSETS.resolve("models/block/"+path+suffix+".json"));
                    String texture=model.getAsJsonObject("textures").get(prefix.isEmpty()?"cross":"plant").getAsString();
                    assertEquals(MOD+"block/"+id+suffix,texture);
                    if(!prefix.isEmpty())assertEquals("minecraft:block/flower_pot_cross",model.get("parent").getAsString());
                    else {
                        assertEquals("minecraft:block/cross",model.get("parent").getAsString());
                        var image=ImageIO.read(ASSETS.resolve("textures/block/"+id+suffix+".png").toFile());
                        assertNotNull(image,texture);
                        assertEquals(16,image.getWidth(),texture);
                        assertEquals(16,image.getHeight(),texture);
                        var pixels=java.util.Arrays.stream(image.getRGB(0,0,16,16,null,0,16))
                                .map(pixel->(pixel>>>24)==0?0:pixel).boxed().toList();
                        assertTrue(pixels.stream().anyMatch(pixel->pixel!=0),texture);
                        assertTrue(artwork.add(pixels),"Repeated artwork "+texture);
                    }
                }
            }
        }
    }

    @Test void pickingAndUnpottingReturnExactlyTheMatchingFlower() throws IOException {
        var pots=json(RES.resolve("data/minecraft/tags/block/flower_pots.json")).getAsJsonArray("values");
        for(String id:NAMES.keySet()) {
            assertTrue(pots.contains(new com.google.gson.JsonPrimitive(MOD+"potted_"+id)));
            assertEquals(Set.of(MOD+id),drops(id));
            assertEquals(Set.of("minecraft:flower_pot",MOD+id),drops("potted_"+id));
        }
    }

    private static Set<String> drops(String path) throws IOException {
        var result=new HashSet<String>();
        for(var pool:json(DATA.resolve("loot_table/blocks/"+path+".json")).getAsJsonArray("pools")) {
            var p=pool.getAsJsonObject();
            assertEquals(1,p.get("rolls").getAsInt(),path);
            var entries=p.getAsJsonArray("entries");
            assertEquals(1,entries.size(),path);
            var entry=entries.get(0).getAsJsonObject();
            assertEquals("minecraft:item",entry.get("type").getAsString(),path);
            assertTrue(result.add(entry.get("name").getAsString()),path);
        }
        return result;
    }
}
