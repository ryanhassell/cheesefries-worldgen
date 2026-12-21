package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementRequirements;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LensFieldNotesTests {
    private static final Path RES=Path.of("src/main/resources");
    private static final List<String> PAGES=List.of("copper_flower","zinc_violet","serpentine_alyssum","milkvetch",
            "rust","copper","float","jade_float");
    private static final String LENS=HandLensItem.OBSERVED;

    @BeforeAll static void prepare() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static JsonObject note(String page) throws IOException {
        var file=RES.resolve("data/realistic_worldgen/advancement/prospecting/"+page+".json");
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    @Test void observationAloneIsEnoughAndNeverClaimsAHarvest() throws IOException {
        for(String page:PAGES) {
            var json=note(page);
            var criteria=json.getAsJsonObject("criteria");
            String original=page.endsWith("float")?"collected_float":"sample";
            assertEquals(2,criteria.size());
            assertEquals("minecraft:impossible",criteria.getAsJsonObject(LENS).get("trigger").getAsString());
            assertEquals(page.endsWith("float")?"minecraft:impossible":"minecraft:inventory_changed",
                    criteria.getAsJsonObject(original).get("trigger").getAsString());
            var requirements=AdvancementRequirements.CODEC.parse(JsonOps.INSTANCE,json.get("requirements")).getOrThrow();
            var reader=new AdvancementProgress();
            var neighbour=new AdvancementProgress();
            reader.update(requirements);
            neighbour.update(requirements);
            assertTrue(reader.grantProgress(LENS));
            assertTrue(reader.isDone(),page);
            assertFalse(reader.grantProgress(LENS));
            assertFalse(reader.getCriterion(original).isDone());
            assertFalse(neighbour.isDone());
            var display=json.getAsJsonObject("display");
            assertFalse(display.get("show_toast").getAsBoolean()||display.get("announce_to_chat").getAsBoolean());
        }
    }

    @Test void savedHarvestRemainsCompleteWhenTheObservationRouteIsAdded() throws IOException {
        for(String page:PAGES) {
            var original=page.endsWith("float")?"collected_float":"sample";
            var old=new AdvancementProgress();
            old.update(new AdvancementRequirements(List.of(List.of(original))));
            old.grantProgress(original);
            var save=AdvancementProgress.CODEC.encodeStart(JsonOps.INSTANCE,old).getOrThrow();
            var restored=AdvancementProgress.CODEC.parse(JsonOps.INSTANCE,save).getOrThrow();
            restored.update(AdvancementRequirements.CODEC.parse(JsonOps.INSTANCE,note(page).get("requirements")).getOrThrow());
            assertTrue(restored.isDone(),page);
            assertFalse(restored.getCriterion(LENS).isDone());
        }
        for(String page:List.of("veins","silver","pan","pyrope","stream_tin","stream_platinum","stream_sapphire","stream_ruby"))
            assertFalse(note(page).getAsJsonObject("criteria").has(LENS),page);
    }

    @Test void fourNamedCluesDescribeWildPlantsAndGiveAComparison() throws IOException {
        var file=RES.resolve("assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertTrue(lang.get("tooltip.realistic_worldgen.hand_lens.use").getAsString().contains("Advancements"));
        var cues=Map.of("copper_flower","stains","zinc_violet","lead or zinc",
                "serpentine_alyssum","jade or platinum","milkvetch","Geiger counter");
        for(var species:SurfaceProspecting.Flower.values()) {
            String id=species.path;
            var text=lang.get("message.realistic_worldgen.hand_lens."+id).getAsString();
            assertTrue(text.contains("%s")&&text.toLowerCase(java.util.Locale.ROOT).contains("wild"),id);
            assertTrue(text.contains(cues.get(id)),id);
            assertTrue(text.replace("%s",lang.get("block.realistic_worldgen."+id).getAsString()).length()<=65,id);
            var sample=note(id).getAsJsonObject("criteria").getAsJsonObject("sample");
            assertTrue(sample.toString().contains("realistic_worldgen:"+id));
        }
    }

    @Test void otherFlowersAndPotsDoNotTeachProspecting() {
        for(var block:List.of(Blocks.DANDELION,Blocks.AZURE_BLUET,Blocks.FLOWER_POT,Blocks.POTTED_POPPY)) {
            assertNull(IndicatorFlowers.species(block));
            assertNull(IndicatorFlowers.hint(block));
        }
    }
}
