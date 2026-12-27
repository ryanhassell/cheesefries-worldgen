package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;

class UraniumSurveyTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    static final Supplier<Boolean> NEVER=()->{throw new AssertionError("unexpected lookup or award");};
    static ItemStack blank() {return new ItemStack(Items.COMPASS);}
    static void log(ItemStack lens,Clue clue,int x) {FieldSurvey.record(lens,new Sample(clue,x,0));}

    @Test void fieldPairCanTravelWithoutTransferringACounterOrInventingCredit() {
        var lens=blank();
        var flower=new BlockPos(-7261,139,-1732);
        var pile=new BlockPos(-7274,131,-1734);
        var face=new BlockPos(-7274,131,-1738);
        FieldSurvey.record(lens,new Sample(MILKVETCH,flower));
        FieldSurvey.record(lens,new Sample(URANIUM,pile));
        var shared=lens.copy();
        var notes=FieldSurvey.read(shared);
        assertEquals(Ore.URANIUM,notes.target());
        assertEquals(LensCue.Tier.CLEAR,HandLensItem.comparison(notes.status(),LensCue.Tier.TRACE));
        assertTrue(notes.local(face));
        var noCounter=FieldSurvey.finish(shared,face,Ore.URANIUM,ItemStack.EMPTY,NEVER,NEVER);
        assertEquals(FieldSurvey.text("counter"),noCounter);
        assertEquals(LensCue.Tier.NEUTRAL,HandLensItem.comparison(noCounter,LensCue.Tier.CLEAR));
        assertEquals(notes,FieldSurvey.read(shared));
        assertEquals(notes,FieldSurvey.read(lens));
    }

    @Test void signsWorkInEitherOrderAndIdentifyTheMissingObservation() {
        for(var first:List.of(MILKVETCH,URANIUM)) {
            var lens=blank();
            log(lens,first,-20);
            var one=FieldSurvey.read(lens);
            assertEquals(FieldSurvey.text(first==MILKVETCH?"start.uranium":"float.uranium"),one.status());
            assertNull(one.target());
            var other=first==MILKVETCH?URANIUM:MILKVETCH;
            log(lens,other,-20);
            log(lens,first,-12);
            log(lens,other,61);
            log(lens,ALYSSUM,-12);
            log(lens,VIOLET,-12);
            log(lens,COPPER,-12);
            assertEquals(one,FieldSurvey.read(lens));
            log(lens,other,60);
            var both=FieldSurvey.read(lens);
            assertEquals(Ore.URANIUM,both.target());
            assertEquals(FieldSurvey.text("seek.uranium"),both.status());
            assertTrue(both.local(new BlockPos(12,10,0)));
            assertFalse(both.local(new BlockPos(11,10,0)));
        }
    }

    @Test void neitherSignAloneNorAPairWithoutACounterChecksGeology() {
        var lens=blank();
        log(lens,MILKVETCH,0);
        FieldSurvey.finish(lens,BlockPos.ZERO,Ore.URANIUM,NEVER,NEVER);
        log(lens,URANIUM,2);
        var before=FieldSurvey.read(lens);
        assertEquals(FieldSurvey.text("different"),FieldSurvey.finish(lens,BlockPos.ZERO,Ore.TIN,NEVER,NEVER));
        assertEquals(FieldSurvey.text("apart"),FieldSurvey.finish(lens,new BlockPos(51,0,0),Ore.URANIUM,NEVER,NEVER));
        assertEquals(FieldSurvey.text("counter"),FieldSurvey.finish(lens,BlockPos.ZERO,Ore.URANIUM,NEVER,NEVER));
        assertEquals(before,FieldSurvey.read(lens));
        assertNull(MineralSurvey.District.forOre(Ore.URANIUM));
    }

    @Test void priorNotesRemainUsable() {
        var lens=blank();
        for(var clue:List.of(PAN_SILVER,CALCITE)) {
            log(lens,clue,clue==CALCITE?10:0);
            var before=FieldSurvey.read(lens);
            log(lens,MILKVETCH,7);
            log(lens,URANIUM,8);
            assertEquals(before,FieldSurvey.read(lens));
        }
        assertEquals(Ore.SILVER,FieldSurvey.read(lens).target());
    }

    static JsonObject resource(String name) throws Exception {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources/"+name+".json"))).getAsJsonObject();
    }

    @Test void sightingUnlocksTheActualRecipeWhileOnlyConfirmationGivesXp() throws Exception {
        var root="data/realistic_worldgen/";
        var unlock=resource(root+"advancement/"+HandLensItem.COUNTER_RECIPE);
        assertEquals("minecraft:impossible",unlock.getAsJsonObject("criteria")
                .getAsJsonObject(HandLensItem.OBSERVED).get("trigger").getAsString());
        assertEquals(1,unlock.getAsJsonArray("requirements").size());
        assertFalse(unlock.getAsJsonObject("rewards").has("experience"));
        var id=resource(root+"recipe/geiger_counter").getAsJsonObject("result").get("id").getAsString();
        assertEquals(id,unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        var page=resource(root+"advancement/prospecting/survey_uranium");
        assertEquals(id,page.getAsJsonObject("display").getAsJsonObject("icon").get("id").getAsString());
        assertEquals("minecraft:impossible",page.getAsJsonObject("criteria")
                .getAsJsonObject("verified").get("trigger").getAsString());
        assertEquals(25,page.getAsJsonObject("rewards").get("experience").getAsInt());
        assertFalse(page.getAsJsonObject("display").get("announce_to_chat").getAsBoolean());
        assertFalse(page.getAsJsonObject("display").get("show_toast").getAsBoolean());
        var lang=resource("assets/realistic_worldgen/lang/en_us");
        for(var key:List.of("start.uranium","float.uranium","seek.uranium","counter"))
            assertTrue(lang.has(FieldSurvey.KEY+key));
        assertTrue(lang.has("message.realistic_worldgen.hand_lens.uranium_float"));
        assertTrue(lang.has("map.realistic_worldgen.prospector.uranium"));
    }
}
