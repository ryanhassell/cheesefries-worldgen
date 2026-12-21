package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue;
import static org.realisticworldgen.fabric.FieldSurvey.Grain;
import static org.realisticworldgen.fabric.FieldSurvey.Notes;
import static org.realisticworldgen.fabric.FieldSurvey.Sample;
import static org.realisticworldgen.fabric.PanChart.text;

class PanChartTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    static final BlockPos X=new BlockPos(-104,72,-104);

    // Same carrier as FieldSurveyTests. Create the actual decoration without a world or terrain reads.
    static ItemStack lens(Sample... samples) {
        var stack=new ItemStack(Items.COMPASS);
        for(var sample:samples) FieldSurvey.record(stack,sample);
        if(samples.length>0) assertEquals(new Notes(samples[0],samples.length==2?samples[1]:null),FieldSurvey.read(stack));
        return stack;
    }
    static Sample at(Clue clue,int offset) {return new Sample(clue,X.east(offset));}
    static ItemStack chart(Ore ore) {
        var stack=new ItemStack(Items.FILLED_MAP);
        stack.set(DataComponents.MAP_ID,new MapId(13));
        MapItemSavedData.addTargetDecoration(stack,X,ProspectorRestock.MARKER+ore.id(),MapDecorationTypes.RED_X);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("Old claim"));
        assertEquals(new SurveyTable.Lead(ore,X.getX(),X.getZ()),SurveyTable.lead(stack));
        return stack;
    }
    static MapItemSavedData paper() {
        return MapItemSavedData.createFresh(X.getX(),X.getZ(),(byte)1,true,true,Level.OVERWORLD);
    }
    static Component compare(ItemStack lens,ItemStack chart) {
        return PanChart.compare(lens,chart,SurveyTable.lead(chart),paper());
    }

    @Test void everyRiverRouteStartsWithARealClueAndStillNeedsASecond() {
        for(var clue:List.of(Clue.PAN_GOLD,Clue.PAN_TIN,Clue.PAN_PLATINUM,Clue.PAN_RUBY,
                Clue.PAN_SAPPHIRE,Clue.PAN_SILVER,Clue.BED_SILVER)) {
            var map=chart(clue.ore);
            var lens=lens(at(clue,192));
            var saved=lens.copy();
            assertEquals(text("one",ProspectingMap.mineral(clue.ore)),compare(lens,map));
            assertTrue(ItemStack.matches(saved,lens));
            assertEquals(text("distant"),compare(lens(at(clue,193)),map));
            assertEquals(text("check"),compare(lens(at(clue,4),at(clue,12)),map));
        }
        assertEquals(text("start"),compare(lens(),chart(Ore.SILVER)));
        assertEquals(text("land"),compare(lens(at(Clue.WIRY,4)),chart(Ore.SILVER)));
    }

    @Test void coarserBarWinsInEitherOrderAndUngradedPairsUseTheLastBar() {
        var chart=chart(Ore.TIN);
        var fine=new Sample(Clue.PAN_TIN,X.getX(),X.getZ(),Grain.FINE);
        for(int d:new int[]{96,97}) {
            var coarse=new Sample(Clue.PAN_TIN,X.getX()+d,X.getZ(),Grain.COARSE);
            var expected=text(d==96?"check":"coarse");
            assertEquals(expected,compare(lens(coarse,fine),chart));
            assertEquals(expected,compare(lens(fine,coarse),chart));
        }
        var silver=chart(Ore.SILVER);
        assertEquals(text("latest"),compare(lens(at(Clue.BED_SILVER,0),at(Clue.PAN_SILVER,97)),silver));
        assertEquals(text("check"),compare(lens(at(Clue.PAN_SILVER,97),at(Clue.BED_SILVER,0)),silver));
    }

    @Test void bankCluesUseTheTighterSurveyBoundaryWithoutCompletingTheSurvey() {
        var map=chart(Ore.GOLD);
        var pan=at(Clue.PAN_GOLD,0);
        for(var pair:List.of(lens(at(Clue.FLAKY,49),pan),lens(pan,at(Clue.FLAKY,49)))) {
            assertEquals(text("bank"),compare(pair,map));
            assertEquals(FieldSurvey.text("apart"),FieldSurvey.finish(pair,X,Ore.GOLD,
                    ()->fail("outside survey"),()->fail("no award")));
        }
        var valid=lens(pan,at(Clue.FLAKY,48));
        assertEquals(text("check"),compare(valid,map));
        assertEquals(FieldSurvey.text("unconfirmed"),FieldSurvey.finish(valid,X,Ore.GOLD,()->false,()->fail("no ore")));
        assertNotNull(FieldSurvey.read(valid));
    }

    @Test void savedHostStaysHistoricalAndEachMapCopyKeepsItsOwnStatus() {
        var map=chart(Ore.SILVER);
        var lens=lens(at(Clue.PAN_SILVER,8),at(Clue.WIRY,2));
        var saved=lens.copy();
        var lead=SurveyTable.lead(map);
        var label=Component.translatable(OreTooltips.KEY_PREFIX+"calcite_silver_ore");
        for(int first:new int[]{0,9}) {
            new SurveyNotes.Note(lead,13,"realistic_worldgen:calcite_silver_ore",72,first,false).write(map);
            var prior=map.copy();
            var copy=map.copy();
            SurveyNotes.unconfirmed(copy,lead);
            assertEquals(SurveyNotes.text("uncertain"),compare(lens,copy));
            assertEquals(text(first==0?"surface":"buried",label),compare(lens,map));
            assertTrue(ItemStack.matches(prior,map));
            assertTrue(ItemStack.matches(saved,lens));
        }
        map.set(DataComponents.MAP_ID,new MapId(14));
        assertEquals(text("check"),compare(lens,map));
    }

    @Test void noSubstitutionBetweenMineralsOrUnsupportedPaper() {
        var gold=lens(at(Clue.PAN_GOLD,2),at(Clue.PAN_GOLD,18));
        assertEquals(text("calcite",ProspectingMap.mineral(Ore.SILVER)),compare(gold,chart(Ore.SILVER)));
        var map=chart(Ore.RUBY);
        assertEquals(text("other",ProspectingMap.mineral(Ore.GOLD),ProspectingMap.mineral(Ore.RUBY)),compare(gold,map));
        var lead=SurveyTable.lead(map);
        var wrong=MapItemSavedData.createFresh(X.getX(),X.getZ(),(byte)1,true,true,Level.NETHER);
        assertEquals(SurveyNotes.text("unsupported"),PanChart.compare(gold,map,lead,wrong));
        assertEquals(SurveyNotes.text("unsupported"),PanChart.compare(gold,map,lead,null));
        map.remove(DataComponents.MAP_DECORATIONS);
        assertEquals(SurveyNotes.text("unsupported"),compare(gold,map));
    }

    @Test void tooltipAndBlankOrLandOnlyLensOfferPanningOnlyOnMatchingRoutes() {
        var routes=List.of(Ore.GOLD,Ore.SILVER,Ore.TIN,Ore.PLATINUM,Ore.RUBY,Ore.SAPPHIRE);
        var blank=lens();
        var land=lens(at(Clue.WIRY,8));
        for(var ore:Ore.values()) {
            if(MineralSurvey.District.forOre(ore)==null) continue;
            var map=chart(ore);
            var lines=new ArrayList<Component>(List.of(Component.empty()));
            SurveyNotes.tooltip(map,lines);
            boolean active=routes.contains(ore);
            assertEquals(active,lines.stream().anyMatch(c->c.getContents().equals(text("tip").getContents())),ore.id());
            assertEquals(active?text("start"):SurveyNotes.text("how"),compare(blank,map),ore.id());
            assertEquals(active?text("land"):SurveyNotes.text("how"),compare(land,map),ore.id());
        }
    }

    @Test void ironAndCoalStillExplainCollectedGoldEvenOnAnnotatedMaps() {
        var gold=lens(at(Clue.PAN_GOLD,8));
        var saved=gold.copy();
        for(var ore:List.of(Ore.IRON,Ore.COAL)) {
            var map=chart(ore);
            var mismatch=text("other",ProspectingMap.mineral(Ore.GOLD),ProspectingMap.mineral(ore));
            assertEquals(mismatch,compare(gold,map));
            new SurveyNotes.Note(SurveyTable.lead(map),13,"minecraft:"+ore.id()+"_ore",72,0,false).write(map);
            var prior=map.copy();
            var lines=new ArrayList<Component>(List.of(Component.empty()));
            SurveyNotes.tooltip(map,lines);
            assertEquals(4,lines.size());
            assertEquals(SurveyNotes.text("field"),compare(lens(),map));
            assertEquals(mismatch,compare(gold,map));
            assertTrue(ItemStack.matches(prior,map));
            assertTrue(ItemStack.matches(saved,gold));
        }
    }

    @Test void ordinaryMapsStayUntouchedAndEveryHintIsTranslated() throws Exception {
        var lines=new ArrayList<Component>(List.of(Component.empty()));
        SurveyNotes.tooltip(new ItemStack(Items.FILLED_MAP),lines);
        assertEquals(1,lines.size());
        SurveyNotes.tooltip(chart(Ore.TIN),lines);
        assertEquals(text("tip").getContents(),lines.get(2).getContents());
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        for(var key:List.of("tip","start","land","calcite","other","distant","one","bank","coarse","latest",
                "check","surface","buried")) assertTrue(lang.has(PanChart.KEY+key),key);
    }
}
