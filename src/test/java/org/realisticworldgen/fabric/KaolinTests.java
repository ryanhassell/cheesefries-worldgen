package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ageing.ShapeAssets;
import org.realisticworldgen.planet.Geology.Province;
import static org.junit.jupiter.api.Assertions.*;

class KaolinTests {
    private static final String MOD = "realistic_worldgen";
    private static final String DATA = "data/" + MOD + "/";
    private static final String ART = "assets/" + MOD + "/";
    private static final List<String> BASES = List.of("kaolin","polished_kaolin","kaolin_bricks");

    private JsonObject read(String path) throws IOException {
        try (var in = getClass().getResourceAsStream("/" + path)) {
            assertNotNull(in, path);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void weatheredShieldOnly() {
        double dry = Double.NEGATIVE_INFINITY;
        for (var p : Province.values())
            assertEquals(p == Province.CRATON, KaolinPocket.suitable(p, .39, .72, dry));
        assertFalse(KaolinPocket.suitable(Province.CRATON, .28, .72, dry));
        assertFalse(KaolinPocket.suitable(Province.CRATON, .39, .60, dry));
        assertFalse(KaolinPocket.suitable(Province.CRATON, .39, .72, 96));
    }

    @Test void oneTileOwnerAndBoundedGeometry() {
        int accepted = 0;
        for (long seed=0; seed<80; seed++) {
            int owners = 0;
            for (int x=-256; x<0; x+=16) for (int z=0; z<256; z+=16) {
                long key = KaolinPocket.key(seed,x,z,0);
                assertEquals(KaolinPocket.key(seed,x,z,4112), KaolinPocket.key(seed,x+4112,z-4112,4112));
                if (key == 0) continue;
                owners++;
                assertTrue(KaolinPocket.inside(key,0,0,0));
                for (int a=-6; a<=6; a++) for (int h=-2; h<=2; h++) {
                    assertFalse(KaolinPocket.inside(key,a,h,6));
                    assertFalse(KaolinPocket.inside(key,-6,h,a));
                }
            }
            assertTrue(owners <= 1);
            accepted += owners;
        }
        assertTrue(accepted > 0 && accepted < 80);
    }

    @Test void onlyTheFurnaceTurnsClayIntoPolishedKaolin() throws IOException {
        var smelt = read(DATA+"recipe/polished_kaolin.json");
        assertEquals("minecraft:smelting", smelt.get("type").getAsString());
        assertEquals(200, smelt.get("cookingtime").getAsInt());
        assertEquals(MOD+":kaolin", smelt.get("ingredient").getAsString());
        assertEquals(JsonParser.parseString("{\"id\":\"realistic_worldgen:polished_kaolin\"}"), smelt.get("result"));
        var bricks = read(DATA+"recipe/kaolin_bricks.json");
        assertEquals(JsonParser.parseString("[\"##\",\"##\"]"), bricks.get("pattern"));
        assertEquals(MOD+":polished_kaolin", bricks.getAsJsonObject("key").get("#").getAsString());
        assertEquals(4, bricks.getAsJsonObject("result").get("count").getAsInt());
        for (int i=1; i<3; i++) {
            var unlock = read(DATA+"advancement/recipes/building_blocks/"+BASES.get(i)+".json");
            var trigger = unlock.getAsJsonObject("criteria").getAsJsonObject("has_block");
            assertEquals(MOD+":"+BASES.get(i-1), trigger.getAsJsonObject("conditions")
                    .getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
            assertEquals(MOD+":"+BASES.get(i), unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        }
    }

    @Test void fullBlockItemsAndExactShapeFamilies() throws IOException {
        var lang = read(ART+"lang/en_us.json");
        for (String base : BASES) {
            String tile = MOD+":block/"+base;
            assertNotNull(getClass().getResource("/"+ART+"textures/block/"+base+".png"));
            var model = read(ART+"models/block/"+base+".json");
            assertEquals("minecraft:block/cube_all", model.get("parent").getAsString());
            assertEquals(tile, model.getAsJsonObject("textures").get("all").getAsString());
            assertEquals(tile, read(ART+"items/"+base+".json").getAsJsonObject("model").get("model").getAsString());
            for (var entry : ShapeAssets.files(MOD,base,tile,true,tile).entrySet())
                assertEquals(entry.getValue(),read(entry.getKey()),entry.getKey());
            var join = read(DATA+"recipe/"+base+"_from_slabs.json");
            String id = MOD+":"+base;
            assertEquals(List.of(id+"_slab",id+"_slab"),join.getAsJsonArray("ingredients").asList().stream()
                    .map(e -> e.getAsString()).toList());
            assertEquals(id, join.getAsJsonObject("result").get("id").getAsString());
            assertEquals(1, join.getAsJsonObject("result").get("count").getAsInt());
            for (String suffix : List.of("","_slab","_stairs","_wall")) {
                String name = base+suffix;
                assertFalse(lang.get("block."+MOD+"."+name).getAsString().isBlank());
                assertNull(getClass().getResource("/"+ART+"textures/item/"+name+".png"));
                assertNull(SampleCatalog.family(Identifier.fromNamespaceAndPath(MOD,name)));
            }
        }
    }
}
