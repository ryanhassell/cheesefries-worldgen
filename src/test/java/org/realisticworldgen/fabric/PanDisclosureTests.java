package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerHost;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class PanDisclosureTests {
    private static final Pattern NAMES=Pattern.compile("(?i)\\b(gold|silver|tin|cassiterite|platinum)\\b");
    private static JsonObject lang;

    @BeforeAll static void setup() throws IOException {
        ProspectorTests.setup();
        lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
    }

    // Translation IDs can contain the answer. Check the text and all its nested arguments.
    private static void neutral(Component line) {
        var tr=assertInstanceOf(TranslatableContents.class,line.getContents());
        assertTrue(lang.has(tr.getKey()),tr.getKey());
        String visible=lang.get(tr.getKey()).getAsString();
        assertFalse(NAMES.matcher(visible).find(),visible);
        for(Object arg:tr.getArgs()) neutral(assertInstanceOf(Component.class,arg));
        line.getSiblings().forEach(PanDisclosureTests::neutral);
    }

    @Test void tinSizeSurvivesBothEmptyTracesAndRecoveries() {
        var empty=PanYield.pan(null,PlacerHost.COARSE,1,0,0);
        for(boolean coarse:new boolean[]{true,false}) {
            var grains=new StreamTin.Grains(coarse,1);
            for(double roll:new double[]{.1,.8}) {
                var draw=StreamTin.resolve(empty,grains,1,roll);
                assertTrue(draw.showsTin());
                assertEquals(roll==.1,draw.recovered());
                var line=GoldPanning.tinLine(draw,Set.of());
                neutral(line);
                assertEquals(Component.translatable("message.realistic_worldgen.gold_pan.field",
                        FieldSurvey.text(coarse?"grain.coarse":"grain.fine"),
                        FieldSurvey.text(coarse?"bearing.bank.tin":"repeat")),line);
                assertEquals(line,GoldPanning.tinLine(draw,Set.of("platinum","silver","gold")));
                assertEquals(draw.line(),GoldPanning.tinLine(draw,Set.of("tin")));
            }
            var spent=StreamTin.resolve(empty,grains,0,0);
            assertTrue(spent.spent());
            assertEquals(spent.line(),GoldPanning.tinLine(spent,Set.of()));
        }
    }

    @Test void compassReadsTheCurrentWithoutIdentifyingAnUnknownGrainOrSpendingAnotherPan() {
        var bed=new BlockPos(0,80,0);
        var compass=new ItemStack(Items.COMPASS);
        for(int reach:List.of(6,7)) for(double roll:List.of(0.0,.99)) {
            var stock=new PanStock();
            var sample=StreamTin.sample(new StreamTinTests.Fork(),0,80,0,PlacerHost.COARSE,
                    cell->cell==19?1:0,cell->reach);
            var draw=StreamTin.draw(stock,sample,PlacerHost.COARSE,0,0,100,.99,roll);
            assertTrue(draw.showsTin());
            assertEquals(roll==0,draw.recovered());
            String size=reach==6?"coarse":"fine";
            var up=RiverBearings.panUpstream(compass,true,bed,n->n<=(reach==6?1:2),
                    ()->RiverBearingsTests.flow(bed,1,0));
            assertEquals(Component.translatable(SalmonReading.KEY+"west"),up);
            var hidden=GoldPanning.tinLine(draw,Set.of(),()->up);
            neutral(hidden);
            assertEquals(RiverBearings.text("grains."+size,up),hidden);
            assertEquals(hidden,GoldPanning.tinLine(draw,Set.of("silver"),()->up));
            var known=GoldPanning.tinLine(draw,Set.of("tin"),()->up);
            assertEquals(Component.translatable("message.realistic_worldgen.stream_tin."+size+".upstream",up),known);
            for(var line:List.of(known,hidden)) {
                var key=((TranslatableContents)line.getContents()).getKey();
                assertTrue(lang.get(key).getAsString().contains("Upstream %s"));
            }
            assertEquals(GoldPanning.tinLine(draw,Set.of()),GoldPanning.tinLine(draw,Set.of(),()->null));
            assertEquals(5,stock.size());
            assertEquals(.70,stock.stock(0,0,100),1e-6);
        }
        assertEquals(1,compass.getCount());
        assertTrue(lang.get("guide.realistic_worldgen.field.tin").getAsString().contains("compass offhand"));
    }

    @Test void emptySpentAndUnusableWaterCannotPointToAMine() {
        var empty=PanYield.pan(null,PlacerHost.COARSE,1,0,0);
        var dry=StreamTin.resolve(empty,null,1,0);
        assertNull(GoldPanning.tinLine(dry,Set.of(),()->fail("empty")));
        var spent=StreamTin.resolve(empty,new StreamTin.Grains(true,1),0,0);
        assertEquals(spent.line(),GoldPanning.tinLine(spent,Set.of(),()->fail("depleted")));
        var bed=RiverBearingsTests.BED;
        var compass=new ItemStack(Items.COMPASS);
        assertNull(RiverBearings.panUpstream(ItemStack.EMPTY,true,bed,n->fail("water"),()->fail("flow")));
        assertNull(RiverBearings.panUpstream(compass,false,bed,n->fail("water"),()->fail("flow")));
        for(int depth:List.of(0,3))
            assertNull(RiverBearings.panUpstream(compass,true,bed,n->n<=depth,()->fail("depth")));
        assertNull(RiverBearings.panUpstream(compass,true,bed,n->n==1,()->null));
        var still=new org.realisticworldgen.planet.RiverFlowSample(5,1,0,.08F,1,0,0,-1,0,0,64,65);
        assertNull(RiverBearings.panUpstream(compass,true,bed,n->n==1,()->still));
        assertNull(RiverBearings.panUpstream(compass,true,bed.above(),n->n<=2,()->RiverBearingsTests.flow(1,0)));
    }

    @Test void platinumKeepsTheRockClueWithoutNamingThePayout() {
        var payout=StreamPlatinum.Sign.NUGGET;
        var line=GoldPanning.platinumLine(payout,Set.of());
        neutral(line);
        assertEquals(Component.translatable(StreamPlatinum.Sign.TRACE.key(true)),line);
        assertEquals(line,GoldPanning.platinumLine(payout,Set.of("tin")));
        assertEquals(Component.translatable(payout.key(false)),GoldPanning.platinumLine(payout,Set.of("platinum")));
        for(var sign:List.of(StreamPlatinum.Sign.SPENT,StreamPlatinum.Sign.TRACE)) {
            assertEquals(Component.translatable(sign.key(false)),GoldPanning.platinumLine(sign,Set.of()));
            neutral(GoldPanning.platinumLine(sign,Set.of()));
        }
    }

    @Test void aMissCanShowColourAndRecordResidueWithoutIdentifyingIt() {
        var reading=GoldPanning.reading(new ProspectingPanTests.Bar(),-5,80,8);
        var trace=new PanYield.Pan(.1,PanYield.Colour.TRACE,false,null);
        var line=GoldPanning.washLine(trace,reading,false,Set.of());
        neutral(line);
        assertEquals(GoldPanning.fieldLine(trace,reading),line);
        var sample=FieldSurvey.gold(new BlockPos(-5,80,8),trace,reading,ItemStack.EMPTY,false);
        assertEquals(FieldSurvey.Clue.PAN_GOLD,sample.clue());
        assertEquals(LensCue.Tier.TRACE,GoldPanning.residue(trace,reading));
    }

    @Test void mixedWashNeedsBothFamiliesRegardlessOfThePrimaryGoldItem() {
        var reading=GoldPanning.reading(new ProspectingPanTests.Bar(),-5,80,8);
        var pan=PanYield.pan(reading,PlacerHost.COARSE,1,0,.5);
        assertTrue(pan.find());
        var ordinary=GoldPanning.fieldLine(pan,reading);
        neutral(ordinary);
        for(var known:List.of(Set.<String>of(),Set.of("gold"),Set.of("silver"),Set.of("tin","platinum")))
            assertEquals(ordinary,GoldPanning.washLine(pan,reading,true,known));
        var both=Set.of("gold","silver");
        assertEquals(ordinary,GoldPanning.washLine(pan,reading,false,both));
        assertEquals(Component.translatable("message.realistic_worldgen.gold_pan.silver"),
                GoldPanning.washLine(pan,reading,true,both));
    }

    @Test void gildedSilverDoesNotIdentifyCopiesOrInventBanks() {
        var recovered=GildedFind.text("recovered");
        var copy=Component.translatable("item.realistic_worldgen.silver_nugget");
        for(var known:List.of(Set.<String>of(),Set.of("gold"))) {
            var line=GoldPanning.silverLine(recovered,false,known);
            neutral(line);
            assertEquals(FieldSurvey.text("bearing.bank.silver"),line);
            assertNull(GoldPanning.silverLine(copy,true,known));
            assertNull(GoldPanning.silverLine(null,false,known));
        }
        assertSame(recovered,GoldPanning.silverLine(recovered,false,Set.of("silver")));
        assertSame(copy,GoldPanning.silverLine(copy,true,Set.of("silver")));
    }
}
