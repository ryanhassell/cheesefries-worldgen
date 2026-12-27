package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.HashSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorMenu.*;

final class GoldSilverComparisonTests {
    private static final String KEY="menu.realistic_worldgen.prospector.";
    private static final Identifier PALE=Identifier.parse("realistic_worldgen:silver_nugget");
    private static final Identifier RAW=Identifier.parse("realistic_worldgen:raw_silver");
    private static final Identifier YELLOW=Identifier.parse("minecraft:gold_nugget");
    private static final Identifier FLAKE=Identifier.parse("realistic_worldgen:gold_flake");
    @BeforeAll static void setup(){ProspectorTests.setup();}

    @Test void bothOrdersOfTheActualLooseFindsOnly() throws IOException {
        var accepted=new HashSet<Identifier>();
        for(var tier:List.of("lean","paystreak","black_sand","pocket")) {
            var path="/data/realistic_worldgen/loot_table/pan/pan_"+tier+".json";
            try(var in=getClass().getResourceAsStream(path)) {
                assertNotNull(in,path);
                var table=JsonParser.parseString(new String(in.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
                for(var e:table.getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries")) {
                    var find=Identifier.parse(e.getAsJsonObject().get("name").getAsString());
                    for(var silver:List.of(PALE,RAW)) {
                        boolean gold=List.of(FLAKE,YELLOW,Identifier.parse("minecraft:raw_gold")).contains(find);
                        assertEquals(gold,metals(silver,find));
                        assertEquals(gold,metals(find,silver));
                        if(gold)accepted.add(find);
                    }
                }
            }
        }
        assertEquals(3,accepted.size());
    }

    @Test void noPartnerForARepeatedMetalHostRubbingImitationOrProcessedBar() {
        for(var id:List.of("minecraft:gold_ingot","realistic_worldgen:silver_ingot","minecraft:brick",
                "minecraft:calcite","realistic_worldgen:calcite_silver_ore","realistic_worldgen:platinum_nugget",
                "realistic_worldgen:raw_tin","other:gold_flake","other:silver_nugget","minecraft:raw_silver",
                "realistic_worldgen:gold_nugget","minecraft:compass","minecraft:filled_map")) {
            var other=Identifier.parse(id);
            for(var real:List.of(PALE,RAW,YELLOW,FLAKE)) {
                assertFalse(metals(real,other));
                assertFalse(metals(other,real));
                assertEquals(Component.translatable(KEY+"hint.invalid"),metalSigns(real,other));
                assertFalse(metals(real,null));
                assertFalse(metals(null,real));
            }
        }
        assertFalse(metals(PALE,RAW));
        assertFalse(metals(YELLOW,FLAKE));
    }

    @Test void theTwoSurfacePatternsAreExamplesNotEvidenceOfOneSharedBody() {
        var gold=Deposits.Ore.GOLD;
        var silver=Deposits.Ore.SILVER;
        assertTrue(Deposits.Type.EPITHERMAL_GOLD.carries(gold));
        assertTrue(Deposits.Type.EPITHERMAL_GOLD.carries(silver));
        assertFalse(Deposits.Type.GOLD_LODE.carries(silver));
        var calcite=Identifier.parse("minecraft:calcite");
        assertTrue(ProspectorGuide.Entry.GOLD.hosts.contains(calcite));
        assertTrue(ProspectorGuide.Entry.SILVER.hosts.contains(calcite));
        assertEquals(OxideRockBlock.Boxwork.WIRY,OxideRockBlock.Boxwork.of(silver));
        assertEquals(OxideRockBlock.Boxwork.FLAKY,OxideRockBlock.Boxwork.of(gold));
    }

    @Test void orderedSignsSurviveTheExistingStudyReportChannel() {
        var silver=Component.translatable(KEY+"metals.silver");
        var gold=Component.translatable(KEY+"metals.gold");
        for(boolean left:List.of(true,false)) {
            var line=left?metalSigns(PALE,FLAKE):metalSigns(FLAKE,PALE);
            assertEquals(Component.translatable(KEY+"metals.signs",left?silver:gold,left?gold:silver),line);
            var report=new Report(23,line,STUDY);
            var bytes=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
            try {
                Report.STREAM.encode(bytes,report);
                var decoded=Report.STREAM.decode(bytes);
                assertEquals(report,decoded);
                assertTrue(decoded.appliesTo(0)&&decoded.appliesTo(18));
                assertEquals(0,bytes.readableBytes());
            } finally {bytes.release();}
        }
    }
}
