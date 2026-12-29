package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.PlanetChunkGenerator.MineralBeds;
import org.realisticworldgen.planet.BlastByproducts;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology.Province;

import static org.junit.jupiter.api.Assertions.*;

final class BauxiteCrustTests {
    private static final double DRY=Double.NEGATIVE_INFINITY;
    private static final Path DATA=Path.of("src/main/resources/data/realistic_worldgen");

    @Test void climateRequiresTheLateriticBranchAndDryCover() {
        assertTrue(BauxiteCrust.ground(.31,.75,DRY,63,66,64));
        assertFalse(BauxiteCrust.ground(.28,1,DRY,63,66,64));
        assertFalse(BauxiteCrust.ground(.75,.60,DRY,63,66,64));
        assertFalse(BauxiteCrust.ground(.75,1,67,63,66,64));
        assertFalse(BauxiteCrust.ground(.75,1,DRY,63,66,63));
        assertFalse(BauxiteCrust.ground(.75,1,DRY,63,65,64));
    }

    private static Deposit cap(Type type,boolean promoted,boolean anchor) {
        return new Deposit(type,7008267689096226680L,-5527.75,287.9,113.63,34,28,6,
                .85,.008,-.006,0,0,promoted,anchor,Province.VOLCANIC);
    }

    @Test void onlyNonIronCapRockChangesAndWrappedCopiesAgree() {
        var d=cap(Type.LATERITE_IRON,false,false);
        var repeat=d.shifted(16384,-16384);
        int selected=0,iron=0,plain=0;
        for(int x=-5534;x<=-5521;x++) for(int z=281;z<=294;z++) for(int y=109;y<=118;y++) {
            var part=d.part(x,y,z);
            boolean found=BauxiteCrust.inSheet(d,part,x,y,z);
            var copy=repeat.part(x+16384,y,z-16384);
            assertEquals(part,copy);
            assertEquals(found,BauxiteCrust.inSheet(repeat,copy,x+16384,y,z-16384));
            if(found) {
                assertEquals(Part.GANGUE,part);
                assertEquals(113,y);
                selected++;
            } else if(part==Part.ORE) iron++;
            else if(part==Part.GANGUE) plain++;
        }
        assertTrue(selected>0&&selected<=32);
        assertTrue(plain>selected&&iron>0);
        for(var t:new Type[]{Type.IRON_CRUST,Type.BANDED_IRON,Type.COAL_SEAM})
            assertFalse(BauxiteCrust.inSheet(cap(t,false,false),Part.GANGUE,-5528,113,288));
        assertFalse(BauxiteCrust.inSheet(cap(Type.LATERITE_IRON,true,false),Part.GANGUE,-5528,113,288));
        assertFalse(BauxiteCrust.inSheet(cap(Type.LATERITE_IRON,false,true),Part.GANGUE,-5528,113,288));
        for(var p:Part.values()) assertEquals(p==Part.GANGUE,BauxiteCrust.inSheet(d,p,-5528,113,288));
    }

    @Test void optInIsFlatAndIndependentOfTheOlderRareBedFlag() throws IOException {
        var codec=MineralBeds.CODEC.codec();
        assertFalse(codec.parse(JsonOps.INSTANCE,JsonParser.parseString("{}")).getOrThrow().greisenPockets());
        for(boolean rare:new boolean[]{false,true}) for(boolean enable:new boolean[]{false,true}) for(boolean onyx:new boolean[]{false,true})
                for(boolean geodes:new boolean[]{false,true}) for(boolean rocks:new boolean[]{false,true})
                for(boolean rooted:new boolean[]{false,true}) for(boolean kaolin:new boolean[]{false,true})
                for(boolean pockets:new boolean[]{false,true}) {
            var expected=new MineralBeds(rare,enable,onyx,geodes,rocks,rooted,kaolin,pockets);
            var json=codec.encodeStart(JsonOps.INSTANCE,expected).getOrThrow();
            assertEquals(rare,json.getAsJsonObject().has("rare_host_beds"));
            assertEquals(enable,json.getAsJsonObject().has("bauxite_crusts"));
            assertEquals(onyx,json.getAsJsonObject().has("cave_onyx"));
            assertEquals(geodes,json.getAsJsonObject().has("micro_geodes"));
            assertEquals(rocks,json.getAsJsonObject().has("lowland_river_rocks"));
            assertEquals(kaolin,json.getAsJsonObject().has("kaolin_pockets"));
            assertEquals(pockets,json.getAsJsonObject().has("greisen_pockets"));
            assertEquals(rooted,json.getAsJsonObject().has("rooted_ventifacts"));
            assertEquals(expected,codec.parse(JsonOps.INSTANCE,json).getOrThrow());
            json.getAsJsonObject().addProperty("rooted_ventifacts",false);
            assertEquals(new MineralBeds(rare,enable,onyx,geodes,rocks,false,kaolin,pockets),codec.parse(JsonOps.INSTANCE,json).getOrThrow());
        }
        for(String size:new String[]{"small","medium","large","very_large"}) {
            var obj=JsonParser.parseString(Files.readString(DATA.resolve("worldgen/world_preset/"+size+".json")))
                    .getAsJsonObject().getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld").get("generator");
            assertEquals(new MineralBeds(true,true,true,true,true,true,true,true),codec.parse(JsonOps.INSTANCE,obj).getOrThrow());
            // A saved planet can have every earlier bed enabled and still predate pockets.
            obj.getAsJsonObject().remove("greisen_pockets");
            var legacy=codec.parse(JsonOps.INSTANCE,obj).getOrThrow();
            assertEquals(new MineralBeds(true,true,true,true,true,true,true,false),legacy);
            var saved=codec.encodeStart(JsonOps.INSTANCE,legacy).getOrThrow();
            assertFalse(saved.getAsJsonObject().has("greisen_pockets"));
            assertEquals(legacy,codec.parse(JsonOps.INSTANCE,saved).getOrThrow());
        }
    }

    @Test void theCubeUsesItsOwnTileInWorldAndInTheInventory() throws IOException {
        var root=Path.of("src/main/resources/assets/realistic_worldgen");
        var model="realistic_worldgen:block/bauxite";
        var states=JsonParser.parseString(Files.readString(root.resolve("blockstates/bauxite.json"))).getAsJsonObject();
        assertEquals(model,states.getAsJsonObject("variants").getAsJsonObject("").get("model").getAsString());
        var item=JsonParser.parseString(Files.readString(root.resolve("items/bauxite.json"))).getAsJsonObject();
        assertEquals(model,item.getAsJsonObject("model").get("model").getAsString());
        var cube=JsonParser.parseString(Files.readString(root.resolve("models/block/bauxite.json"))).getAsJsonObject();
        assertEquals("minecraft:block/cube_all",cube.get("parent").getAsString());
        assertEquals(model,cube.getAsJsonObject("textures").get("all").getAsString());
        assertTrue(Files.isRegularFile(root.resolve("textures/block/bauxite.png")));
        for(String tag:new String[]{"mineable/pickaxe","blocks_motion_no_leaves"}) {
            var path=DATA.resolveSibling("minecraft").resolve("tags/block/"+tag+".json");
            var list=JsonParser.parseString(Files.readString(path)).getAsJsonObject().getAsJsonArray("values");
            assertTrue(list.contains(new com.google.gson.JsonPrimitive("realistic_worldgen:bauxite")));
        }
    }

    @Test void oneRawDropUsesTheExistingStandaloneDiscoveryAndBlastRow() throws IOException {
        var id="realistic_worldgen:raw_bauxite";
        assertEquals("raw_bauxite",SampleCatalog.family(Identifier.parse("realistic_worldgen:bauxite")));
        assertEquals("raw_bauxite",SampleCatalog.family(Identifier.parse(id)));
        assertNull(SampleCatalog.family(Identifier.parse("realistic_worldgen:laterite")));
        var pools=JsonParser.parseString(Files.readString(DATA.resolve("loot_table/blocks/bauxite.json")))
                .getAsJsonObject().getAsJsonArray("pools");
        assertEquals(1,pools.size());
        var pool=pools.get(0).getAsJsonObject();
        assertEquals(1,pool.get("rolls").getAsInt());
        var entries=pool.getAsJsonArray("entries");
        assertEquals(1,entries.size());
        assertEquals(JsonParser.parseString("{\"type\":\"minecraft:item\",\"name\":\""+id+"\"}"),entries.get(0));
        var blast=JsonParser.parseString(Files.readString(DATA.resolve("recipe/iron_nugget_from_blasting_raw_bauxite.json"))).getAsJsonObject();
        assertEquals("minecraft:blasting",blast.get("type").getAsString());
        assertEquals(id,blast.get("ingredient").getAsString());
        assertEquals("minecraft:iron_nugget",blast.getAsJsonObject("result").get("id").getAsString());
        assertEquals(new BlastByproducts.Row("realistic_worldgen:gallium_nugget",.25,.50),BlastByproducts.rowFor("raw_bauxite"));
        assertFalse(Files.exists(DATA.resolve("recipe/iron_nugget_from_smelting_raw_bauxite.json")));
    }
}
