package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;

class RiverSamplesTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    record Route(Clue pan,Clue rock,Clue loose) {}
    static final List<Route> ROUTES=List.of(new Route(PAN_RUBY,MARBLE,RUBY),new Route(PAN_SAPPHIRE,BASALT,SAPPHIRE),
            new Route(PAN_PLATINUM,ULTRAMAFIC,PLATINUM));
    static ItemStack blank() {return new ItemStack(Items.COMPASS);}
    static void record(ItemStack lens,Clue clue,int x) {FieldSurvey.record(lens,new Sample(clue,x,4));}

    @Test void spentOrEmptyBedsCannotCreateEvidence() {
        for(var sign:List.of(StreamCorundum.Sign.NONE,StreamCorundum.Sign.SPENT,StreamCorundum.Sign.RUBY,StreamCorundum.Sign.SAPPHIRE))
            assertNull(RiverSamples.crystal(BlockPos.ZERO,sign,ItemStack.EMPTY));
        for(var sign:List.of(StreamPlatinum.Sign.NONE,StreamPlatinum.Sign.SPENT))
            assertNull(RiverSamples.platinum(BlockPos.ZERO,sign,ItemStack.EMPTY));
        var red=RiverSamples.crystal(BlockPos.ZERO,StreamCorundum.Sign.RED,ItemStack.EMPTY);
        var blue=RiverSamples.crystal(BlockPos.ZERO,StreamCorundum.Sign.BLUE,ItemStack.EMPTY);
        var grey=RiverSamples.platinum(BlockPos.ZERO,StreamPlatinum.Sign.TRACE,ItemStack.EMPTY);
        assertEquals(new Sample(PAN_RUBY,0,0),red);
        assertEquals(new Sample(PAN_SAPPHIRE,0,0),blue);
        assertEquals(new Sample(PAN_PLATINUM,0,0),grey);
        for(var s:List.of(red,blue,grey)) {
            var tag=s.save();
            tag.putString("grain","COARSE");
            assertNull(Sample.load(tag),"no implied grain size");
        }
    }

    @Test void compareOnlySeparateNearbyOppositeCrystalSigns() {
        var ordinary=Component.literal("pan");
        for(var pair:List.of(List.of(PAN_RUBY,PAN_SAPPHIRE),List.of(PAN_SAPPHIRE,PAN_RUBY))) {
            var first=new Sample(pair.getFirst(),0,0);
            var other=pair.getLast();
            for(var far:List.of(new Sample(other,5,6),new Sample(other,193,0),
                    new Sample(other,Integer.MIN_VALUE,Integer.MAX_VALUE),new Sample(PAN_PLATINUM,12,0),
                    new Sample(PAN_GOLD,10,0),new Sample(first.clue(),8,0)))
                assertSame(ordinary,RiverSamples.contrast(first,far,ordinary));
            for(int dx:new int[]{-8,192}) assertNotSame(ordinary,RiverSamples.contrast(first,new Sample(other,dx,0),ordinary));
        }
    }

    @Test void bareRockRequiresMatchingPanAndCannotStealOldSurveys() {
        for(var r:ROUTES) {
            var lens=blank();
            record(lens,r.rock,0);
            assertNull(FieldSurvey.read(lens));
            record(lens,r.loose,0);
            assertNull(RiverSamples.active(FieldSurvey.read(lens)));
            record(lens,r.rock,4);
            assertNull(FieldSurvey.read(lens).second());
            record(lens,r.pan,8);
            assertEquals(r.pan.ore,FieldSurvey.read(lens).target());
            assertNull(RiverSamples.active(FieldSurvey.read(lens)));
            var complete=lens.copy();
            record(lens,r.rock,16);
            assertTrue(ItemStack.matches(complete,lens));
            FieldSurvey.clear(lens);
            record(lens,PAN_GOLD,0);
            record(lens,PAN_GOLD,10);
            var saved=lens.copy();
            record(lens,r.rock,14);
            record(lens,r.pan,30);
            assertNull(RiverSamples.active(FieldSurvey.read(lens)));
            assertTrue(ItemStack.matches(saved,lens));
        }
    }

    @Test void stepThroughTheBarsAndBringTheSearchOntoTheBank() {
        for(var r:ROUTES) {
            var lens=blank();
            record(lens,r.pan,-8);
            record(lens,r.pan,0);
            record(lens,r.pan,8);
            var bars=FieldSurvey.read(lens);
            assertEquals(0,bars.first().x());
            assertEquals(bars.second(),RiverSamples.active(bars));
            assertTrue(bars.river());
            assertEquals(0,bars.sorting());
            record(lens,r.rock,201);
            record(lens,r.rock,8);
            assertEquals(bars,FieldSurvey.read(lens));
            record(lens,r.rock,200);
            var pair=FieldSurvey.read(lens);
            assertFalse(pair.river());
            assertEquals(r.pan.ore,pair.target());
            assertEquals(bars.second(),pair.first());
            assertEquals(pair,FieldSurvey.read(lens.copy()));
            assertEquals(r.rock,pair.second().clue());
            assertTrue(pair.local(new BlockPos(248,12,4)));
            assertFalse(pair.local(new BlockPos(249,12,4)));
            assertFalse(pair.local(new BlockPos(8,12,4)));
        }
    }

    @Test void comparisonsAndBothStartingOrdersHaveDirections() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var r:ROUTES) {
            for(String stage:List.of("start.","river.","other.","float.","seek."))
                assertTrue(lang.has(FieldSurvey.KEY+stage+r.pan.ore.id()));
            assertTrue(lang.has(FieldSurvey.KEY+"bank."+r.rock.id()));
        }
        for(String key:List.of("red_blue","blue_red")) assertTrue(lang.has(FieldSurvey.KEY+key));
    }
}
