package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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
