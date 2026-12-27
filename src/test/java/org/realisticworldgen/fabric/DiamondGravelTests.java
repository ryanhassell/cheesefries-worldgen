package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiamondGravelTests {
    private static final Path ROOT=Path.of("src/main/resources");
    private static final String PACK="assets/realistic_worldgen/";
    private static JsonObject json(String path) throws Exception {
        return JsonParser.parseString(Files.readString(ROOT.resolve(path+".json"))).getAsJsonObject();
    }

    @Test void onlyStrongTransportGetsTheDenseTier() {
        for(int q=0;q<=255;q++) assertEquals(q>=128,DepositBlocks.denseDiamond(q/255.0));
        for(double invalid:new double[]{-1,1.01,Double.NaN,Double.POSITIVE_INFINITY})
            assertFalse(DepositBlocks.denseDiamond(invalid));
        assertFalse(DepositBlocks.denseDiamond(Math.nextDown(.5)));
        assertTrue(DepositBlocks.denseDiamond(.5));
    }

    @Test void everyBrushStageKeepsItsTierPatternOrderAndWeight() throws Exception {
        var variants=json(PACK+"blockstates/diamond_gravel").getAsJsonObject("variants");
        assertEquals(8,variants.size());
        var names=new HashSet<String>();
        for(boolean rich:new boolean[]{false,true}) for(int stage=0;stage<4;stage++) {
            var choices=variants.getAsJsonArray("dusted="+stage+",rich="+rich);
            assertEquals(4,choices.size());
            for(int i=0;i<4;i++) {
                String stem=(rich?"rich_":"")+"diamond_gravel_"+"abcd".charAt(i)+"_"+stage;
                var choice=choices.get(i).getAsJsonObject();
                String id="realistic_worldgen:block/"+stem;
                assertEquals(id,choice.get("model").getAsString());
                assertEquals(i==0?3:2,choice.get("weight").getAsInt());
                var model=json(PACK+"models/block/"+stem);
                assertEquals("minecraft:block/cube_all",model.get("parent").getAsString());
                assertEquals(id,model.getAsJsonObject("textures").get("all").getAsString());
                assertTrue(Files.size(ROOT.resolve(PACK+"textures/block/"+stem+".png"))>0);
                assertTrue(names.add(stem));
            }
        }
        assertEquals(32,names.size());
    }

    @Test void keepOneArchaeologyRollAndNoPlaceableOrPannableItem() throws Exception {
        String data="data/realistic_worldgen/";
        var table=json(data+"loot_table/archaeology/placer_diamond");
        assertEquals("minecraft:archaeology",table.get("type").getAsString());
        assertEquals(1,table.getAsJsonArray("pools").size());
        var pool=table.getAsJsonArray("pools").get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        int total=0,diamonds=0;
        for(var entry:pool.getAsJsonArray("entries")) {
            var e=entry.getAsJsonObject();
            int weight=e.get("weight").getAsInt();
            total+=weight;
            if(e.get("name").getAsString().equals("minecraft:diamond")) diamonds+=weight;
        }
        assertEquals(62,total);
        assertEquals(8,diamonds);
        for(String tag:List.of("pannable","gravels"))
            assertFalse(json(data+"tags/block/"+tag).toString().contains("diamond_gravel"));
        assertTrue(json("data/minecraft/tags/block/mineable/shovel").toString().contains("realistic_worldgen:diamond_gravel"));
        for(String dir:List.of("items","models/item")) assertFalse(Files.exists(ROOT.resolve(PACK+dir+"/diamond_gravel.json")));
    }

    @Test void garnetAndGuideTeachBrushingWithoutPromisingLoot() throws Exception {
        var lang=json(PACK+"lang/en_us");
        assertEquals("Diamond Gravel",lang.get("block.realistic_worldgen.diamond_gravel").getAsString());
        var hints=new HashSet<String>();
        for(String tier:List.of("lean","rich")) {
            String hint=lang.get("message.realistic_worldgen.diamond_gravel."+tier).getAsString();
            assertTrue(hint.contains("Brush")&&hint.contains("pan "));
            hints.add(hint);
        }
        assertEquals(2,hints.size());
        assertTrue(lang.get("tooltip.realistic_worldgen.garnet.gravel").getAsString().contains("gravel"));
        var guide=lang.get("guide.realistic_worldgen.field.diamond").getAsString();
        var note=lang.get("advancements.realistic_worldgen.field_notes.red_grains.description").getAsString();
        var linked=lang.get("guide.realistic_worldgen.field.diamond.linked").getAsString();
        assertFalse(guide.contains("garnet"));
        assertTrue(linked.contains("garnet"));
        assertFalse(note.contains("garnet"));
        for(var line:List.of(guide,linked,note)) assertTrue(line.contains("Brush")&&line.contains("pan "));
    }
}
