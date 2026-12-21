package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ReddBlock.Part;
import static org.realisticworldgen.fabric.ReddBlock.Stage;

class ReddInspectionTests {
    private static final String KEY="message.realistic_worldgen.redd.";

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static TranslatableContents translation(Component reading) {
        return assertInstanceOf(TranslatableContents.class,reading.getContents());
    }

    @Test void aPitNeverClaimsEggsOrChecksForAGuard() {
        for(var stage:Stage.values())
            assertEquals(KEY+"pit",translation(ReddBlock.inspection(Part.PIT,stage,()->fail("pit"))).getKey());
    }

    @Test void emptyAndSmotheredMoundsRemainDistinctWithoutSearchingForFish() {
        for(var stage:new Stage[]{Stage.EMPTY,Stage.SILTED})
            assertEquals(KEY+stage.getSerializedName(),translation(
                    ReddBlock.inspection(Part.TAIL,stage,()->fail("spent bed"))).getKey());
    }

    @Test void aGuardCanLeaveBetweenClicksWithoutHidingTheStage() {
        for(var stage:new Stage[]{Stage.FRESH,Stage.EYED,Stage.ALEVIN}) {
            var calls=new AtomicInteger();
            for(boolean present:new boolean[]{true,false}) {
                var message=translation(ReddBlock.inspection(Part.TAIL,stage,()->{
                    calls.incrementAndGet();
                    return present;
                }));
                assertEquals(1,calls.getAndSet(0));
                if(present) {
                    assertEquals(KEY+"guarded",message.getKey());
                    message=translation(assertInstanceOf(Component.class,message.getArgs()[0]));
                }
                assertEquals(KEY+stage.getSerializedName(),message.getKey());
            }
        }
    }

    @Test void liveMoundsMatchTheActualRoeLootAndHaveTranslatedReadings() throws IOException {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve(
                "assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertTrue(lang.has(KEY+"pit"));
        assertTrue(lang.get(KEY+"guarded").getAsString().contains("%s"));
        var pools=JsonParser.parseString(Files.readString(root.resolve(
                "data/realistic_worldgen/loot_table/blocks/redd.json"))).getAsJsonObject().getAsJsonArray("pools");
        var expected=new HashSet<String>();
        for(var stage:Stage.values()) {
            assertTrue(lang.has(KEY+stage.getSerializedName()));
            if(stage.alive()) expected.add(stage.getSerializedName());
        }
        var found=new HashSet<String>();
        for(var pool:pools) {
            var p=pool.getAsJsonObject();
            for(var entry:p.getAsJsonArray("entries")) {
                if(!"realistic_worldgen:salmon_roe".equals(entry.getAsJsonObject().get("name").getAsString())) continue;
                for(var term:p.getAsJsonObject("condition").getAsJsonArray("terms")) {
                    var state=term.getAsJsonObject().getAsJsonObject("state");
                    assertEquals("tail",state.get("part").getAsString());
                    found.add(state.get("stage").getAsString());
                }
            }
        }
        assertEquals(Set.of("fresh","eyed","alevin"),found);
        assertEquals(expected,found);
    }
}
