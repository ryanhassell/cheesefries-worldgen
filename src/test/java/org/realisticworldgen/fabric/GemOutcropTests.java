package org.realisticworldgen.fabric;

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

class GemOutcropTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    record Route(Clue loose,Clue host,Ore ore) {}
    static final List<Route> ROUTES=List.of(new Route(LAPIS,LAPIS_BAND,Ore.LAPIS),new Route(GARNET,GNEISS,Ore.GARNET));
    static void log(ItemStack lens,Clue c,int x) {FieldSurvey.record(lens,new Sample(c,x,-20));}
    static ItemStack lens() {return new ItemStack(Items.COMPASS);}

    @Test void onlyTheRightRockAndDifferentColumnAdvanceTheLooseStone() {
        for(var r:ROUTES) {
            assertTrue(HillsideFloat.carries(r.ore));
            var tool=lens();
            log(tool,r.host,0);
            assertNull(FieldSurvey.read(tool));
            log(tool,r.loose,0);
            var old=tool.copy();
            for(var clue:Clue.values()) if(clue!=r.host) {
                log(tool,clue,7);
                assertTrue(ItemStack.matches(old,tool),clue.name());
            }
            for(int x:new int[]{0,81,Integer.MIN_VALUE,Integer.MAX_VALUE}) log(tool,r.host,x);
            assertTrue(ItemStack.matches(old,tool));
            log(tool,r.host,80);
            var notes=FieldSurvey.read(tool);
            assertSame(r.ore,notes.target());
            assertSame(r.host,notes.anchor().clue());
            assertEquals(notes,FieldSurvey.read(tool.copy()));
            assertTrue(notes.local(new BlockPos(128,70,-20)));
            assertFalse(notes.local(new BlockPos(129,70,-20)));
        }
    }

    @Test void marbleBankStillRequiresPannedRubyForTheRiverRoute() {
        var lens=lens();
        log(lens,RUBY,0);
        log(lens,MARBLE,2);
        assertNull(FieldSurvey.read(lens).target());
        FieldSurvey.clear(lens);
        log(lens,PAN_RUBY,0);
        log(lens,MARBLE,190);
        assertEquals(Ore.RUBY,FieldSurvey.read(lens).target());
        var before=lens.copy();
        for(var c:List.of(LAPIS,GARNET,GNEISS,MARBLE)) log(lens,c,1);
        assertTrue(ItemStack.matches(before,lens));
        assertEquals(Ore.RUBY,MARBLE.ore);
        assertFalse(MARBLE.canStart());
    }

    @Test void neverGrantWithoutARealLocalWitness() {
        Supplier<Boolean> no=()->{throw new AssertionError("unexpected check");};
        for(var r:ROUTES) {
            var tool=lens();
            var p=new BlockPos(2,68,-20);
            log(tool,r.loose,0);
            FieldSurvey.finish(tool,p,r.ore,no,no);
            log(tool,r.host,1);
            var before=tool.copy();
            FieldSurvey.finish(tool,p,Ore.DIAMOND,no,no);
            FieldSurvey.finish(tool,p.east(48),r.ore,no,no);
            FieldSurvey.finish(tool,p,r.ore,()->null,no);
            FieldSurvey.finish(tool,p,r.ore,()->false,no);
            FieldSurvey.finish(tool,p,r.ore,()->true,()->null);
            assertTrue(ItemStack.matches(before,tool));
            FieldSurvey.finish(tool,p,r.ore,()->true,()->true);
            assertNull(FieldSurvey.read(tool));
        }
    }

    @Test void bothSurveysUseTheExistingQuietLensReward() throws Exception {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var r:ROUTES) {
            var id=r.ore.id();
            var entry=JsonParser.parseString(Files.readString(root.resolve(
                    "data/realistic_worldgen/advancement/prospecting/survey_"+id+".json"))).getAsJsonObject();
            assertEquals("realistic_worldgen:prospecting/lens",entry.get("parent").getAsString());
            assertEquals("minecraft:impossible",entry.getAsJsonObject("criteria").getAsJsonObject("verified").get("trigger").getAsString());
            assertEquals(25,entry.getAsJsonObject("rewards").get("experience").getAsInt());
            var display=entry.getAsJsonObject("display");
            assertFalse(display.get("show_toast").getAsBoolean()||display.get("announce_to_chat").getAsBoolean());
            for(var k:List.of("title","description")) assertTrue(lang.has(display.getAsJsonObject(k).get("translate").getAsString()));
            for(var k:List.of("start.","seek.","other.")) assertTrue(lang.has(FieldSurvey.KEY+k+id));
            assertTrue(lang.has(FieldSurvey.KEY+"bank."+r.host.id()));
        }
    }
}
