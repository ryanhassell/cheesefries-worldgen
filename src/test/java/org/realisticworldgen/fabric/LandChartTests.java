package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;
import static org.realisticworldgen.fabric.PanChart.text;
import static org.realisticworldgen.fabric.PanChartTests.*;

class LandChartTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void recordedClueLiesRelativeToXAndOnlyTheFinalSurveyRadiusCounts() {
        var map=chart(Ore.COPPER);
        var saved=map.copy();
        var start=at(COPPER,1);
        for(var end:List.of(at(STAIN,48),at(STAIN,-48))) {
            var journal=lens(start,end);
            var before=journal.copy();
            var direction=Component.translatable(SalmonReading.KEY+(end.x()>X.getX()?"east":"west"));
            assertEquals(text("land_check",text("land_side",end.label(),direction)),compare(journal,map));
            assertTrue(FieldSurvey.read(journal).local(X));
            assertTrue(ItemStack.matches(before,journal));
        }
        for(var end:List.of(at(STAIN,49),new Sample(STAIN,X.east(34).south(34)))) {
            var journal=lens(start,end);
            assertEquals(text("land_far",end.label()),compare(journal,map));
            assertFalse(FieldSurvey.read(journal).local(X));
        }
        var same=at(FLOWER,0);
        assertEquals(text("land_check",text("land_at",same.label())),compare(lens(start,same),map));
        assertTrue(ItemStack.matches(saved,map));
    }

    @Test void mixedIndicatorsResolveAgainstEachOtherBeforeConsultingTheMap() {
        var lead=chart(Ore.LEAD);
        var zinc=chart(Ore.ZINC);
        var journal=lens(at(VIOLET,-5),new Sample(ZINC,X.north().east()));
        var where=text("land_side",FieldSurvey.read(journal).anchor().label(),
                Component.translatable(SalmonReading.KEY+"north-east"));
        assertEquals(text("land_other",ProspectingMap.mineral(Ore.ZINC),ProspectingMap.mineral(Ore.LEAD)),
                compare(journal,lead));
        assertEquals(text("land_check",where),compare(journal,zinc));
        var jade=at(JADE,-48);
        var stream=at(COBBLE,-49);
        for(var pair:List.of(lens(jade,stream),lens(stream,jade))) {
            assertEquals(jade,FieldSurvey.read(pair).anchor());
            assertEquals(text("land_check",text("land_side",jade.label(),
                    Component.translatable(SalmonReading.KEY+"west"))),compare(pair,chart(Ore.JADE)));
        }
    }

    @Test void historicalSectionRemainsPrivateAndCannotVerifyTheSurvey() {
        var map=chart(Ore.IRON);
        var lead=SurveyTable.lead(map);
        var rust=at(BANDED,0);
        var where=text("land_at",rust.label());
        var journal=ProspectorGuideTests.reload(lens(at(IRON,-4),rust));
        var before=journal.copy();
        for(int first:new int[]{0,5}) {
            new SurveyNotes.Note(lead,13,"minecraft:iron_ore",85,first,false).write(map);
            var saved=map.copy();
            var uncertain=map.copy();
            SurveyNotes.unconfirmed(uncertain,lead);
            assertEquals(SurveyNotes.text("uncertain"),compare(journal,uncertain));
            assertEquals(text(first==0?"land_surface":"land_buried",where),compare(journal,map));
            assertEquals(SurveyNotes.text("unsupported"),PanChart.compare(journal,map,lead,null));
            assertTrue(ItemStack.matches(saved,map));
        }
        assertEquals(FieldSurvey.text("unconfirmed"),FieldSurvey.finish(journal,X,Ore.IRON,
                ()->false,()->fail("a map is not a mineral specimen")));
        assertTrue(ItemStack.matches(before,journal));
    }

    @Test void noAssumptionsAboutCaveHeightOrIncompleteOrRiverReadings() {
        var map=chart(Ore.IRON);
        for(var other:List.of(lens(),lens(at(IRON,1)),lens(at(LIMONITE,0),at(IRON,3)),
                lens(at(IRON,3),at(LIMONITE,0)),lens(at(URANIUM,1),at(MILKVETCH,2)))) {
            assertFalse(PanChart.landPair(FieldSurvey.read(other)));
            assertEquals(SurveyNotes.text("how"),compare(other,map));
        }
        assertEquals(text("check"),compare(lens(at(PAN_GOLD,10),at(FLAKY,0)),chart(Ore.GOLD)));
        assertEquals(text("check"),compare(lens(at(FLAKY,0),at(PAN_GOLD,10)),chart(Ore.GOLD)));
    }

    @Test void completedLensReusesMapHintSlotAndAllResponsesAreLocalized() throws Exception {
        var journal=lens(at(FLOWER,1),at(STAIN,0));
        var lines=new ArrayList<Component>(List.of(Component.empty(),Component.empty(),Component.empty(),Component.empty()));
        FieldSurvey.tooltip(journal,lines);
        assertEquals(7,lines.size());
        assertEquals(text("land_tip").getContents(),lines.get(3).getContents());
        var lang=JsonParser.parseString(Files.readString(
                Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var key:List.of("tip","other","far","at","side","check","surface","buried"))
            assertTrue(lang.has(PanChart.KEY+"land_"+key),key);
    }
}
