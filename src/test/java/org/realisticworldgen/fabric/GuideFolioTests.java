package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuide.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.*;

final class GuideFolioTests {
    @BeforeAll static void prepare() { ProspectorGuideTests.setup(); }

    @Test void readsOnlyThisVolumeAndNeverAppendsMissingEntries() {
        var volume = reload(GuideDiscoveries.merge(plain(), Set.of("kyanite")));
        var before = volume.copy();
        var folio = GuideFolio.open(volume);
        assertNotNull(folio);
        assertEquals(49, folio.total());
        assertEquals(43, folio.comparable());
        assertEquals(6, folio.pairCount());
        assertEquals(1, folio.minerals().size());
        var page = folio.minerals().getFirst();
        assertEquals("kyanite", page.key());
        assertEquals(Supplement.KYANITE.hint(), page.host());
        assertEquals(Supplement.KYANITE.hosts, page.rocks());
        assertNull(page.notes());
        assertFalse(page.matched());
        assertEquals(0, folio.compared());
        assertTrue(folio.pairs().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> folio.minerals().clear());
        assertTrue(ItemStack.matches(before, volume));
    }

    @Test void comparisonIsEarnedByTheTwoEntriesNotByCompletingAChart() {
        var onlyGold = add(Entry.GOLD, plain());
        var first = examine(null, CALCITE, onlyGold).replacement();
        var second = add(Entry.SILVER, first);
        var reloaded = GuideFolio.open(reload(second));
        assertEquals(1, reloaded.compared());
        assertTrue(reloaded.pairs().isEmpty());
        var both = GuideFolio.open(reload(examine(null, CALCITE, second).replacement()));
        assertEquals(2, both.compared());
        assertEquals(1, both.pairs().size());
        var pair = both.pairs().getFirst();
        assertEquals("gold", pair.first().key());
        assertEquals("silver", pair.second().key());
        assertTrue(pair.first().matched() && pair.second().matched());
        assertEquals(PAIRS.getFirst().page(), pair.page());
        assertTrue(reloaded.pairs().isEmpty());
    }

    @Test void oldCopiedBooksAndCompleteCollectionShowEveryNoteOnce() {
        var original = add(Entry.COAL, plain());
        var pages = original.get(DataComponents.WRITTEN_BOOK_CONTENT);
        original.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
                pages.title(), pages.author(), 2, pages.pages(), true));
        original.set(DataComponents.CUSTOM_NAME, Component.literal("Cave notes"));
        var old = GuideFolio.open(reload(original));
        assertEquals(1, old.minerals().size());
        assertEquals("coal", old.minerals().getFirst().key());
        var all = new Collection();
        all.include(SampleCatalog.ids());
        all.matched().addAll(ALL);
        all.compared().addAll(FINDS);
        var folio = GuideFolio.open(reload(all.write(original)));
        var plates = folio.minerals();
        assertEquals(folio.total(), plates.size());
        assertEquals(SampleCatalog.ids(), plates.stream().map(GuideFolio.Plate::key).collect(Collectors.toSet()));
        assertEquals(folio.comparable(), plates.stream().filter(GuideFolio.Plate::matched).count());
        assertEquals(folio.pairCount(), folio.pairs().size());
        assertEquals("diamond", plates.get(16).key());
        assertEquals("rhodochrosite", plates.get(32).key());
        assertEquals(Set.of("raw_bauxite", "peridot", "uranium", "bronze_nugget", "chromium_nugget", "gallium_nugget"),
                plates.stream().filter(p -> p.host() == null).map(GuideFolio.Plate::key).collect(Collectors.toSet()));
        assertTrue(plates.stream().allMatch(p -> (p.host() != null) == p.matched()));
    }

    @Test void onlyRecordedSurveyMineralsHaveAnOrderAtTheTable() {
        var book = GuideDiscoveries.merge(plain(), SampleCatalog.ids());
        var volume = reload(book);
        var before = volume.copy();
        var pages = GuideFolio.open(volume).minerals();
        assertEquals(19, ProspectorOrders.count());
        assertEquals(ProspectorOrders.count(), pages.stream().filter(p -> p.survey() >= 0).count());
        for (var page : pages) {
            var index = page.survey();
            if (index < 0) {
                assertTrue(ALL.stream().noneMatch(entry -> entry.ore.id().equals(page.key())));
            } else {
                assertEquals(page.key(), ALL.get(index).ore.id());
                assertTrue(ProspectorOrders.price(index) > 0);
            }
        }
        assertTrue(ItemStack.matches(before, volume));
    }

    @Test void guideUsesRequireOnlyTheSampleFamiliesInTheirRecipes() throws IOException {
        var root = Path.of("src/main/resources");
        var lang = JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        String key = "gui.realistic_worldgen.notebook.";
        String devices = lang.get(key + "use.devices").getAsString();
        String dose = lang.get(key + "use.fever_thermometer").getAsString();
        for (String item : List.of("gallium_switch", "gallium_solar_cell", "fever_thermometer")) {
            var recipe = JsonParser.parseString(Files.readString(root.resolve(
                    "data/realistic_worldgen/recipe/" + item + ".json"))).getAsJsonObject();
            var samples = new HashMap<String, Integer>();
            java.util.function.Consumer<String> count = id -> {
                String family = SampleCatalog.family(Identifier.parse(id));
                if (family != null) samples.merge(family, 1, Integer::sum);
            };
            if (recipe.has("pattern")) {
                var keys = recipe.getAsJsonObject("key");
                for (var row : recipe.getAsJsonArray("pattern"))
                    for (char c : row.getAsString().toCharArray())
                        if (c != ' ') count.accept(keys.get(String.valueOf(c)).getAsString());
            } else {
                for (var ingredient : recipe.getAsJsonArray("ingredients")) count.accept(ingredient.getAsString());
            }
            assertEquals("realistic_worldgen:" + item, recipe.getAsJsonObject("result").get("id").getAsString());
            boolean tool = item.equals("fever_thermometer");
            assertEquals(tool ? Map.of("gallium_nugget", 3, "tin", 1) : Map.of("gallium_nugget", 1), samples);
            assertTrue((tool ? dose : devices).contains(lang.get((tool ? "item." : "block.")
                    + "realistic_worldgen." + item).getAsString()));
        }
        assertTrue(dose.contains("three gallium nuggets") && dose.contains("one tin nugget"));
        String unlinked = lang.get(key + "extra.gallium_nugget.unlinked").getAsString() + " " + devices
                + " " + lang.get(key + "use.gallium_switch").getAsString()
                + " " + lang.get(key + "use.gallium_solar_cell").getAsString();
        assertFalse(unlinked.toLowerCase(Locale.ROOT).matches("(?s).*\\b(tin|bauxite|lead|uranium)\\b.*"));
        assertFalse(lang.get(key + "extra.uranium.unlinked").getAsString().toLowerCase(Locale.ROOT).contains("lead"));
    }

    @Test void uraniumDoesNotNameTheLiningUntilLeadIsRecorded() {
        String key = "gui.realistic_worldgen.notebook.extra.uranium";
        var volume = reload(GuideDiscoveries.merge(plain(), Set.of("uranium")));
        var before = volume.copy();
        var first = GuideFolio.open(volume).minerals().getFirst();
        assertEquals(Component.translatable(key + ".unlinked"), first.field());
        var expanded = reload(GuideDiscoveries.merge(volume, Set.of("lead")));
        var linked = GuideFolio.open(expanded).minerals().stream()
                .filter(p -> p.key().equals("uranium")).findFirst().orElseThrow();
        assertEquals(Component.translatable(key), linked.field());
        assertEquals(first, GuideFolio.open(volume).minerals().getFirst());
        assertTrue(ItemStack.matches(before, volume));
    }

    @Test void bauxiteNamesOnlyTheMaterialsRecordedInThisCopy() {
        String extra = "gui.realistic_worldgen.notebook.extra.";
        var nugget = reload(GuideDiscoveries.merge(plain(), Set.of("gallium_nugget")));
        var before = nugget.copy();
        var only = GuideFolio.open(nugget).minerals().getFirst();
        assertEquals(Component.translatable(extra + "gallium_nugget.unlinked"), only.field());
        assertTrue(ItemStack.matches(before, nugget));

        var ore = reload(GuideDiscoveries.merge(plain(), Set.of("raw_bauxite")));
        var raw = GuideFolio.open(ore).minerals().getFirst();
        assertEquals("raw_bauxite", raw.key());
        assertEquals(Component.translatable("item.realistic_worldgen.raw_bauxite"), raw.name());
        assertEquals(Component.translatable(extra + "raw_bauxite"), raw.field());
        assertNull(raw.host());
        assertFalse(raw.matched());
        assertEquals(-1, raw.survey());

        var both = reload(GuideDiscoveries.merge(nugget, Set.of("raw_bauxite")));
        var pair = GuideFolio.open(both);
        assertEquals(2, pair.minerals().size());
        assertEquals(Component.translatable(extra + "gallium_nugget"), pair.minerals().getFirst().field());
        assertEquals(raw.field(), pair.minerals().getLast().field());
        var all = GuideFolio.open(reload(GuideDiscoveries.merge(both, Set.of("iron"))));
        assertEquals(Component.translatable(extra + "raw_bauxite").append(" ")
                .append(Component.translatable(extra + "raw_bauxite.iron")), all.minerals().getLast().field());
        assertEquals(0, all.compared());
        assertEquals(only, GuideFolio.open(nugget).minerals().getFirst());
    }

    @Test void ordinaryAndTamperedVolumesKeepVanillaReader() {
        assertNull(GuideFolio.open(null));
        assertNull(GuideFolio.open(ItemStack.EMPTY));
        assertNull(GuideFolio.open(plain()));
        assertNull(GuideFolio.open(new ItemStack(Items.WRITABLE_BOOK)));
        var book = add(Entry.IRON, plain());
        assertNull(GuideFolio.open(book.copyWithCount(2)));
        var single = book.copy();
        single.remove(DataComponents.CUSTOM_DATA);
        assertNull(GuideFolio.open(single));
        single = book.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, single, n -> n.getCompoundOrEmpty(TAG).putBoolean("new_edition", true));
        assertNull(GuideFolio.open(single));
        var old = book.get(DataComponents.WRITTEN_BOOK_CONTENT);
        book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
                old.title(), old.author(), 0, List.of(Filterable.passThrough(Component.literal("Private notes"))), true));
        assertNull(GuideFolio.open(book));
        assertEquals("Private notes", book.get(DataComponents.WRITTEN_BOOK_CONTENT).pages().getFirst().raw().getString());
    }
}
