package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposits.Ore;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;

class JadeTrailTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    static ItemStack lens() {return new ItemStack(Items.COMPASS);}
    static void log(ItemStack lens,Clue clue,int x) {FieldSurvey.record(lens,new Sample(clue,x,-5));}

    @Test void aFlowerNeverChoosesBetweenPlatinumAndJadeWithoutEvidence() {
        var alone=lens();
        log(alone,ALYSSUM,0);
        log(alone,SERPENTINITE,5);
        log(alone,ALYSSUM,8);
        log(alone,ULTRAMAFIC,12);
        log(alone,PAN_GOLD,17);
        assertNull(FieldSurvey.read(alone).target());
        for(var clue:List.of(COBBLE,CLUSTER,JADE,PLATINUM,PAN_PLATINUM)) for(boolean reverse:List.of(true,false)) {
            var l=lens();
            log(l,reverse?ALYSSUM:clue,0);
            log(l,reverse?clue:ALYSSUM,11);
            assertEquals(clue.ore,FieldSurvey.read(l).target());
        }
    }

    @Test void wetComparisonsMoveOneNoteAndNeverVerify() {
        for(var a:List.of(COBBLE,CLUSTER)) for(var b:List.of(COBBLE,CLUSTER)) {
            var l=lens();
            CustomData.update(DataComponents.CUSTOM_DATA,l,t->t.putInt("crew",37));
            log(l,a,0);
            var start=l.copy();
            log(l,b,7);
            log(l,b,129);
            log(l,b,Integer.MIN_VALUE);
            assertTrue(ItemStack.matches(start,l));
            log(l,b,-8);
            var notes=FieldSurvey.read(l);
            assertEquals(a==CLUSTER&&b==COBBLE?new Sample(a,0,-5):new Sample(b,-8,-5),notes.first());
            assertNull(notes.second());
            assertNull(notes.target());
            assertEquals(37,l.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("crew",0));
            assertNotNull(FieldSurvey.conflict(new Sample(a,0,0),new Sample(b,16,0)));
        }
    }

    @Test void wetToLandUsesTheBankInEitherOrder() {
        for(var wet:List.of(COBBLE,CLUSTER)) for(var bank:List.of(ALYSSUM,JADE)) for(boolean reverse:List.of(false,true)) {
            var l=lens();
            log(l,reverse?bank:wet,reverse?128:0);
            log(l,reverse?wet:bank,reverse?-1:129);
            assertNull(FieldSurvey.read(l).target());
            log(l,reverse?wet:bank,reverse?0:128);
            var notes=FieldSurvey.read(l);
            assertEquals(Ore.JADE,notes.target());
            assertEquals(128,notes.anchor().x());
            assertFalse(notes.river());
            assertTrue(notes.local(new BlockPos(176,64,-5)));
            assertFalse(notes.local(new BlockPos(177,64,-5)));
            assertFalse(notes.local(new BlockPos(0,64,-5)));
        }
    }

    @Test void emptyHandHostNeedsConcreteJadeAndDifferentColumn() {
        for(var a:Clue.values()) {
            var l=lens();
            log(l,SERPENTINITE,0);
            assertNull(FieldSurvey.read(l));
            log(l,a,0);
            log(l,SERPENTINITE,0);
            var initial=l.copy();
            log(l,SERPENTINITE,16);
            if(a==CLUSTER||a==COBBLE||a==JADE) {
                assertNull(FieldSurvey.read(initial).target());
                assertEquals(Ore.JADE,FieldSurvey.read(l).target());
                assertEquals(SERPENTINITE,FieldSurvey.read(l).second().clue());
            } else assertTrue(ItemStack.matches(initial,l));
        }
    }

    @Test void oldPanAndCompletedSurveysArePreserved() {
        var l=lens();
        log(l,PAN_SILVER,0);
        log(l,PAN_SILVER,9);
        var start=l.copy();
        for(var clue:List.of(ALYSSUM,COBBLE,CLUSTER,JADE,SERPENTINITE)) log(l,clue,22);
        assertTrue(ItemStack.matches(start,l));
        FieldSurvey.clear(l);
        log(l,COBBLE,0);
        log(l,JADE,14);
        start=l.copy();
        log(l,CLUSTER,30);
        log(l,SERPENTINITE,33);
        assertTrue(ItemStack.matches(start,l));
    }

    @Test void fieldGuideAndAllLabelsAreAvailable() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:List.of("start.cobble","start.cluster","start.alyssum","start.jade","seek.jade",
                "jade.earlier","jade.later","jade.similar","bank.cobble","bank.cluster","bank.serpentinite"))
            assertTrue(lang.has(FieldSurvey.KEY+key),key);
        assertTrue(lang.get("advancements.realistic_worldgen.field_notes.green_stones.description").getAsString().contains("empty off hand"));
    }
}
