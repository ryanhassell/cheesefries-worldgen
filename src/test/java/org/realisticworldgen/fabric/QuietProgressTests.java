package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementRequirements;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class QuietProgressTests {
    private static final Path RES=Path.of("src/main/resources");
    private static final List<String> FINDS=List.of("root","flakes","silver","stream_tin","veins","chromite","saltpeter","deep_heaps");
    private static final List<String> FIELD=List.of("pan","pipe_study","jade_float","pyrope","stream_ruby","stream_sapphire","stream_platinum");
    private static final List<String> SURVEYS=List.of("garnet","jade","lead","platinum","ruby","sapphire","silver",
            "tin","uranium","zinc");
    private static final Set<String> ICONS=Set.of("minecraft:writable_book","minecraft:stone_pickaxe","minecraft:gravel",
            "minecraft:calcite","minecraft:sand","minecraft:water_bucket","minecraft:brush","minecraft:basalt",
            "realistic_worldgen:marble","realistic_worldgen:gneiss","realistic_worldgen:serpentinite",
            "realistic_worldgen:peridotite","realistic_worldgen:oxide_rock","realistic_worldgen:greisen",
            "realistic_worldgen:geiger_counter","realistic_worldgen:gold_pan","realistic_worldgen:breccia");
    private static final Pattern ANSWER=Pattern.compile(
            "(?i)\\b(gold|silver|tin|cassiterite|chromite|manganese|saltpeter|jade|garnet|pyrope|ruby|sapphire|corundum|"
                    +"platinum|lead|uranium|uraninite|zinc|galena|sphalerite)\\b");

    @BeforeAll static void prepare() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(RES.resolve(path+".json"))).getAsJsonObject();
    }

    private static JsonObject page(String id) throws IOException {
        return json("data/realistic_worldgen/advancement/prospecting/"+id);
    }

    private static void silent(JsonObject display) {
        assertFalse(display.get("announce_to_chat").getAsBoolean());
        assertFalse(display.get("show_toast").getAsBoolean());
    }

    private static Set<String> pages() {
        var all=new HashSet<>(FINDS);
        all.addAll(FIELD);
        for(var ore:SURVEYS) all.add("survey_"+ore);
        return all;
    }

    @Test void fieldNotesUseLandmarksOrToolsAndDecodeEvenWithoutALanguagePack() throws IOException {
        var labels=json("assets/realistic_worldgen/lang/en_us");
        var used=new HashSet<String>();
        for(var id:pages()) {
            var display=page(id).getAsJsonObject("display");
            silent(display);
            var icon=display.getAsJsonObject("icon");
            assertEquals(Set.of("id"),icon.keySet(),id);
            assertTrue(ICONS.contains(icon.get("id").getAsString()),id);
            for(var field:List.of("title","description")) {
                var component=display.getAsJsonObject(field);
                assertEquals(Set.of("translate","fallback"),component.keySet(),id);
                var key=component.get("translate").getAsString();
                assertTrue(key.startsWith("advancements.realistic_worldgen.field_notes.")&&used.add(key),key);
                var text=labels.get(key).getAsString();
                assertFalse(text.isBlank()||ANSWER.matcher(text).find(),id+" "+text);
                assertEquals(text,component.get("fallback").getAsString(),id);
                var parsed=ComponentSerialization.CODEC.parse(JsonOps.INSTANCE,component).getOrThrow();
                assertEquals(text,parsed.getString(),id);
            }
        }
    }

    @Test void deepHeapsBelongsToTheFirstFindWithoutNamingTheSample() throws IOException {
        var note=page("deep_heaps");
        assertEquals("realistic_worldgen:prospecting/root",note.get("parent").getAsString());
        var display=note.getAsJsonObject("display");
        assertTrue(display.get("hidden").getAsBoolean());
        assertEquals("minecraft:gravel",display.getAsJsonObject("icon").get("id").getAsString());
        var hint=display.getAsJsonObject("description").get("fallback").getAsString();
        for(String token:List.of("two neighbors","clay and gravel","six blocks each way")) assertTrue(hint.contains(token));
        var items=note.getAsJsonObject("criteria").getAsJsonObject("sample").getAsJsonObject("conditions")
                .getAsJsonArray("items");
        assertEquals(1,items.size());
        assertEquals("realistic_worldgen:manganese_nodule",items.get(0).getAsJsonObject().get("items").getAsString());
    }

    @Test void inventoryFindsKeepTheOriginalItemsAndNeverAwardRecipesOrExperience() throws IOException {
        for(var id:FINDS) {
            var entry=page(id);
            assertFalse(entry.has("rewards"),id);
            var key=id.equals("veins")?"field_sample":"sample";
            var criterion=entry.getAsJsonObject("criteria").getAsJsonObject(key);
            assertEquals("minecraft:inventory_changed",criterion.get("trigger").getAsString());
            var items=criterion.getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject().get("items");
            var paths=new HashSet<String>();
            if(items.isJsonArray()) items.getAsJsonArray().forEach(item->paths.add(item.getAsString()));
            else paths.add(items.getAsString());
            var expected=switch(id) {
                case "root" -> List.of("raw_silver","raw_tin","gold_flake","manganese_nodule");
                case "veins" -> List.of("raw_silver","gold_flake");
                case "flakes" -> List.of("gold_flake");
                case "silver" -> List.of("raw_silver","silver_nugget");
                case "stream_tin" -> List.of("raw_tin","tin_nugget");
                case "deep_heaps" -> List.of("manganese_nodule");
                case "chromite" -> List.of("raw_chromite");
                case "saltpeter" -> List.of("saltpeter");
                default -> throw new AssertionError(id);
            };
            for(var item:expected) assertTrue(paths.contains("realistic_worldgen:"+item),id);
        }
        var help=page("root").getAsJsonObject("display").getAsJsonObject("description").get("fallback").getAsString();
        for(var token:List.of("flint","book","Test")) assertTrue(help.contains(token));
    }

    @Test void everyVerifiedSurveyRemainsSilentAndPaysOnce() throws IOException {
        var ores=new HashSet<>(SURVEYS);
        ores.addAll(List.of("copper","gold","iron","lapis"));
        for(var ore:ores) {
            var entry=page("survey_"+ore);
            silent(entry.getAsJsonObject("display"));
            assertEquals("realistic_worldgen:prospecting/lens",entry.get("parent").getAsString());
            assertEquals(25,entry.getAsJsonObject("rewards").get("experience").getAsInt());
            var criteria=entry.getAsJsonObject("criteria");
            assertEquals(Set.of("verified"),criteria.keySet());
            assertEquals("minecraft:impossible",criteria.getAsJsonObject("verified").get("trigger").getAsString());
            var progress=new AdvancementProgress();
            progress.update(AdvancementRequirements.allOf(criteria.keySet()));
            assertTrue(progress.grantProgress("verified"));
            assertTrue(progress.isDone());
            assertFalse(progress.grantProgress("verified"));
        }
    }

    @Test void panAndPipeStudyTeachTheComparisonWithoutNamingTheHeldGrain() throws IOException {
        var pan=page("pan").getAsJsonObject("display").getAsJsonObject("description").get("fallback").getAsString();
        assertTrue(pan.contains("compass offhand")&&pan.contains("red grains"));
        var pipe=page("pipe_study");
        assertEquals(30,pipe.getAsJsonObject("rewards").get("experience").getAsInt());
        for(var key:List.of("cap","interior","diamond")) {
            var criterion=pipe.getAsJsonObject("criteria").getAsJsonObject(key);
            assertEquals("minecraft:impossible",criterion.get("trigger").getAsString());
        }
        var hint=pipe.getAsJsonObject("display").getAsJsonObject("description").get("fallback").getAsString();
        assertTrue(hint.contains("red grain offhand"));
    }

    @Test void oldPartialAndCompleteProgressSurviveEveryPresentationChange() throws IOException {
        for(var id:pages()) {
            var page=page(id);
            var keys=switch(id) {
                case "root" -> List.of("sample","collected_float");
                case "veins" -> List.of("field_sample","vein_rock");
                case "jade_float" -> List.of("collected_float","observed_with_lens");
                case "pyrope" -> List.of("panned_pyrope");
                case "pipe_study" -> List.of("cap","interior","diamond");
                case "stream_platinum","stream_ruby","stream_sapphire" -> List.of("panned_"+id.substring(7));
                default -> List.of(id.startsWith("survey_")?"verified":"sample");
            };
            assertEquals(Set.copyOf(keys),page.getAsJsonObject("criteria").keySet(),id);
            var previous=id.equals("root")||id.equals("jade_float")
                    ?AdvancementRequirements.anyOf(keys):AdvancementRequirements.allOf(keys);
            var current=page.has("requirements")
                    ?AdvancementRequirements.CODEC.parse(JsonOps.INSTANCE,page.get("requirements")).getOrThrow()
                    :AdvancementRequirements.allOf(keys);
            for(int mask=0;mask<(1<<keys.size());mask++) {
                var old=new AdvancementProgress();
                old.update(previous);
                for(int i=0;i<keys.size();i++) if((mask&(1<<i))!=0) old.grantProgress(keys.get(i));
                var data=AdvancementProgress.CODEC.encodeStart(JsonOps.INSTANCE,old).getOrThrow();
                var loaded=AdvancementProgress.CODEC.parse(JsonOps.INSTANCE,data).getOrThrow();
                loaded.update(current);
                assertEquals(old.isDone(),loaded.isDone(),id);
                for(var key:keys) assertEquals(old.getCriterion(key).isDone(),loaded.getCriterion(key).isDone(),id);
            }
        }
    }
}
