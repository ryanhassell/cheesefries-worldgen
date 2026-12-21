package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProspectingPanTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static class Bar implements PlacerGold.Inputs {
        boolean boulder;
        double water=82,gold=.75;
        public int seaLevel(){return 63;}
        public long seed(){return 5;}
        public int cell(int x,int z){return 0;}
        public double gold(int cell){return gold;}
        public int reach(int cell){return 4;}
        public double diamond(int cell){return 0;}
        public double confluence(int cell){return 0;}
        public boolean boulder(int x,int z,PlanetModel.Sample s){return boulder;}
        public PlanetModel.Sample column(int x,int z){
            return new PlanetModel.Sample(80.9,water,0,0,0,0,0,0,0,0,Sediment.GRAVEL,
                    0,0,.7,82,Double.NaN,0,0,0,0,0);
        }
        public PlacerTraps.Site traps(int x,int z,PlanetModel.Sample s){
            return new PlacerTraps.Site(0,.5,-.3,.01,.8,0,0,0,1,0,0,0,0,0,0);
        }
    }

    @Test void onlyRealRiverLayersReadColour() {
        var bar=new Bar();
        for(int y=77;y<=80;y++) assertEquals(PlacerGold.Trap.BAR,GoldPanning.reading(bar,0,y,0).trap());
        for(int y:new int[]{-31,76,81,210}) assertNull(GoldPanning.reading(bar,0,y,0));
        bar.boulder=true;
        assertNull(GoldPanning.reading(bar,0,80,0));
        bar.boulder=false;bar.water=87;
        assertNull(GoldPanning.reading(bar,0,80,0));
        bar.water=82;bar.gold=0;
        assertNull(GoldPanning.reading(bar,0,80,0));
    }

    @Test void twoPlayersShareTheBedAcrossReloadsAndFloods() {
        var data=new GoldPanSavedData();
        var sample=GoldPanning.reading(new Bar(),-5,80,8);
        var first=GoldPanning.plain(data.stock(),sample,PlacerHost.COARSE,-5,8,100,.99,.5);
        assertFalse(first.find());
        assertEquals(PanYield.Colour.RICH,first.colour());
        assertTrue(GoldPanning.fieldLine(first,sample).toString().contains("gold_pan.trap.bar"));
        assertEquals(.85,data.stock().stock(-4,8,100),1e-6);
        assertEquals(1,data.stock().stock(-4,9,100));
        data.touch(100);
        data.stock().sweep(100,64,(x,z)->600);
        var json=GoldPanSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow();
        var saved=GoldPanSavedData.CODEC.parse(JsonOps.INSTANCE,json).getOrThrow();
        assertEquals(data.rows(),saved.rows());
        assertEquals(5,saved.stock().size());
        var next=GoldPanning.plain(saved.stock(),sample,PlacerHost.COARSE,-5,8,100,0,.5);
        assertEquals(first.rEff()*.7,next.rEff(),1e-6);
        assertTrue(next.find());
        for(int i=0;i<6;i++) next=GoldPanning.plain(saved.stock(),sample,PlacerHost.COARSE,-5,8,100,.99,.9);
        assertTrue(next.pannedOut());
        assertEquals(GoldPanning.colourLine(next),GoldPanning.fieldLine(next,sample));
        assertEquals(200,saved.stock().entry(-5,8).wetTicks());
        for(int i=1;i<=5;i++) saved.stock().sweep(100+i*200,64,(x,z)->600);
        assertEquals(0,saved.stock().size());
        assertEquals(1,saved.stock().stock(-5,8,1100));
    }

    @Test void barrenAndGildedBedsKeepTheirOwnRules() {
        var stock=new PanStock();
        var pan=GoldPanning.plain(stock,null,PlacerHost.COARSE,2,6,0,0,0);
        assertFalse(pan.find());
        assertEquals(0,stock.size());
        assertEquals(GoldPanning.colourLine(pan),GoldPanning.fieldLine(pan,null));
        var pos=new BlockPos(1,2,3);
        var held=GoldPanning.gildedSource(true,PlacerLoot.LEAN,31,PlacerLoot.PAYSTREAK,pos);
        assertEquals(GoldPanning.Origin.HELD,held.origin());
        var seeded=GoldPanning.gildedSource(false,PlacerLoot.LEAN,31,PlacerLoot.PAYSTREAK,pos);
        assertEquals(31,seeded.seed());
        assertEquals(PlacerLoot.LEAN,seeded.table());
        assertEquals(PlacerLoot.PAYSTREAK,GoldPanning.gildedSource(false,null,0,PlacerLoot.PAYSTREAK,pos).table());
    }

    @Test void targetCannotMoveChangeHandsOrCrossLogicalSides() {
        record PlayerId(int id) {}
        var client=new PlayerId(4);
        var server=new PlayerId(4);
        var map=GoldPanItem.<PlayerId>targets();
        var hand=InteractionHand.MAIN_HAND;
        var pos=new BlockPos.MutableBlockPos(2,6,1);
        var target=new GoldPanItem.Target(Level.OVERWORLD,pos,Blocks.GRAVEL,hand);
        map.put(client,target);
        assertNull(map.get(server));
        map.put(server,target);
        map.remove(client);
        pos.move(0,0,1);
        assertFalse(target.matches(Level.OVERWORLD,pos,Blocks.GRAVEL,hand));
        assertFalse(target.matches(Level.OVERWORLD,target.pos(),Blocks.SAND,hand));
        assertFalse(target.matches(Level.NETHER,target.pos(),Blocks.GRAVEL,hand));
        assertFalse(target.matches(Level.OVERWORLD,target.pos(),Blocks.GRAVEL,InteractionHand.OFF_HAND));
        assertTrue(map.remove(server).matches(Level.OVERWORLD,new BlockPos(2,6,1),Blocks.GRAVEL,hand));
        assertNull(map.remove(server));
    }

    @Test void recipeBookUsesIngredientsAndEveryTrapIsTranslated() throws IOException {
        var root=Path.of("src/main/resources");
        var recipes=root.resolve("data/realistic_worldgen");
        for(var entry:Map.of("tools/gold_pan","minecraft:iron_ingot","misc/gold_nugget_from_gold_flakes","realistic_worldgen:gold_flake",
                "building_blocks/black_sand_from_pinches","realistic_worldgen:black_sand_pinch").entrySet()) {
            String path=entry.getKey();
            String name=path.substring(path.indexOf('/')+1);
            var file=recipes.resolve("advancement/recipes/"+path+".json");
            var json=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            assertEquals("realistic_worldgen:"+name,json.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
            var conditions=json.getAsJsonObject("criteria").getAsJsonObject("has_ingredient").getAsJsonObject("conditions");
            assertEquals(entry.getValue(),conditions.getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
            assertEquals(1,json.getAsJsonArray("requirements").size());
            try(var recipe=getClass().getResourceAsStream("/data/realistic_worldgen/recipe/"+name+".json")) {
                assertNotNull(recipe);
                assertTrue(new String(recipe.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).contains(entry.getValue()));
            }
        }
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var trap:PlacerGold.Trap.values())
            assertTrue(lang.has("message.realistic_worldgen.gold_pan.trap."+trap.name().toLowerCase(java.util.Locale.ROOT)));
    }
}
