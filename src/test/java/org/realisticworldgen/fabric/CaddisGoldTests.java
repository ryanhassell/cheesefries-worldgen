package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.PlacerHost.*;

class CaddisGoldTests {
    @BeforeAll static void prepare() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for(var item:List.of(Items.STICK,Items.FLINT)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    static class Bar extends ProspectingPanTests.Bar {
        int columns,sites;
        boolean missing;
        double grade=.01;
        @Override public PlanetModel.Sample column(int x,int z) {
            columns++;
            return super.column(x,z);
        }
        @Override public PlacerTraps.Site traps(int x,int z,PlanetModel.Sample s) {
            sites++;
            return missing?null:new PlacerTraps.Site(0,.5,-.3,grade,.8,0,0,0,1,0,0,0,0,0,0);
        }
    }

    @Test void theSameGoodAndRichBoundaryAsAFreshPan() {
        for(var host:List.of(SAND,COARSE,BLACK_SAND)) {
            for(double gold:new double[]{0,PlacerGold.P_MIN,Math.nextDown(PanYield.GOOD),PanYield.GOOD,PanYield.RICH,.85}) {
                var in=new Bar();
                in.gold=gold;
                assertEquals(gold>=PanYield.GOOD,CaddisGold.flecks(in,-6,80,12,host));
                assertEquals(1,in.columns);
                assertEquals(gold<PlacerGold.P_MIN?0:1,in.sites);
                var pan=GoldPanning.reading(in,-6,80,12);
                var colour=PanYield.pan(pan,host,1,.99,.99).colour();
                assertEquals(colour==PanYield.Colour.GOOD||colour==PanYield.Colour.RICH,CaddisGold.good(pan,host));
            }
        }
    }

    @Test void honourHostAndIgnoreDepletion() {
        var in=new Bar();
        var r=GoldPanning.reading(in,0,80,0);
        assertEquals(PanYield.Colour.NONE,PanYield.pan(r,COARSE,0,.1,.1).colour());
        assertTrue(CaddisGold.good(r,COARSE));
        var sandOnly=new PlacerGold.Reading(.8,1,r.fining(),r.site(),r.trap(),0,1,1,.01,.2,1,0,1,0);
        assertTrue(CaddisGold.good(sandOnly,SAND));
        for(var h:List.of(COARSE,BLACK_SAND,FINE)) assertFalse(CaddisGold.good(sandOnly,h));
        assertFalse(CaddisGold.good(null,SAND));
    }

    @Test void noSignalOnDrySlackDeepOrBarrenGround() {
        var in=new Bar();
        for(double water:new double[]{Double.NaN,Double.NEGATIVE_INFINITY,80,87}) {
            in.water=water;
            assertFalse(CaddisGold.flecks(in,0,80,0,COARSE));
        }
        in.water=82;
        for(int y:new int[]{76,81}) assertFalse(CaddisGold.flecks(in,0,y,0,COARSE));
        in.boulder=true;
        assertFalse(CaddisGold.flecks(in,0,80,0,COARSE));
        assertEquals(0,in.sites);
        in.boulder=false;
        in.missing=true;
        assertFalse(CaddisGold.flecks(in,0,80,0,COARSE));
        in.missing=false;
        in.grade=Math.nextDown(RiverMargins.SLACK_GRADE);
        assertFalse(CaddisGold.flecks(in,0,80,0,COARSE));
        in.grade=RiverMargins.SLACK_GRADE;
        assertTrue(CaddisGold.flecks(in,0,80,0,COARSE));
        in.gold=0;
        assertFalse(CaddisGold.flecks(in,0,80,0,COARSE));
        in.gold=Double.NaN;
        assertFalse(CaddisGold.flecks(in,0,80,0,COARSE));
    }

    @Test void onlyShallowOpenWater() {
        var air=Blocks.AIR.defaultBlockState();
        var water=Blocks.WATER.defaultBlockState();
        assertTrue(CaddisGold.open(air,air,true));
        assertTrue(CaddisGold.open(water,air,true));
        assertFalse(CaddisGold.open(water,air,false));
        assertFalse(CaddisGold.open(water,water,true));
        assertFalse(CaddisGold.open(Blocks.STONE.defaultBlockState(),air,true));
        assertFalse(CaddisGold.open(water.setValue(LiquidBlock.LEVEL,2),air,true));
    }

    @Test void mixedTubesPreserveLootCountsAndOtherDrops() {
        // Vanilla items stand in for a mod block item in the plain registry bootstrap.
        var first=new ItemStack(Items.STICK);
        var others=new ItemStack(Items.STICK,3);
        var bonus=new ItemStack(Items.FLINT);
        for(int n=0;n<=4;n++) {
            var result=CaddisGold.split(Items.STICK,List.of(first,bonus,others),n);
            assertSame(bonus,result.get(1));
            assertEquals(4,result.stream().filter(s->s.is(Items.STICK)).mapToInt(ItemStack::getCount).sum());
            assertEquals(n,result.stream().filter(CaddisGold::marked).mapToInt(ItemStack::getCount).sum());
            for(var s:result) if(CaddisGold.marked(s)) {
                assertTrue(s.get(DataComponents.ITEM_NAME).toString().contains("caddis_case.gold"));
                assertEquals(1,s.get(DataComponents.LORE).lines().size());
            }
        }
        assertFalse(CaddisGold.marked(first)||CaddisGold.marked(others));
        assertEquals(1,CaddisGold.split(Items.STICK,List.of(first),4).getFirst().getCount());
        assertTrue(CaddisGold.split(Items.STICK,List.of(),4).isEmpty());
    }

    @Test void caseAloneUnlocksASilentNoteAndTheExistingModelsHideAllReadings() throws Exception {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        var notes=root.resolve("data/realistic_worldgen/advancement/prospecting");
        var note=JsonParser.parseString(Files.readString(notes.resolve("caddis.json"))).getAsJsonObject();
        assertEquals("realistic_worldgen:prospecting/root",note.get("parent").getAsString());
        assertTrue(Files.readString(notes.resolve("root.json")).contains("realistic_worldgen:caddis_case"));
        var display=note.getAsJsonObject("display");
        for(var key:List.of("show_toast","announce_to_chat")) assertFalse(display.get(key).getAsBoolean());
        for(var key:List.of("title","description")) assertTrue(lang.has(display.getAsJsonObject(key).get("translate").getAsString()));
        for(var key:List.of("gold","gold.hint")) assertTrue(lang.has("item.realistic_worldgen.caddis_case."+key));
        var parts=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/blockstates/caddis_case.json")))
                .getAsJsonObject().getAsJsonArray("multipart");
        assertEquals(12,parts.size());
        for(var part:parts) assertEquals(java.util.Set.of("bed","tubes"),part.getAsJsonObject().getAsJsonObject("when").keySet());
    }
}
