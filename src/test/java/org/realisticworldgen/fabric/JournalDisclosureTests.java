package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.plain;
import static org.realisticworldgen.fabric.ProspectorGuideTests.reload;

final class JournalDisclosureTests {
    private static JsonObject lang;

    @BeforeAll static void setup() throws Exception {
        ProspectorGuideTests.setup();
        lang = JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
    }

    // Resolve the actual English entry, including nested host names, without replacing global Language.
    private static String english(Component component) {
        if (component == null) return "";
        String line;
        if (component.getContents() instanceof TranslatableContents t) {
            assertTrue(lang.has(t.getKey()), t.getKey());
            var args = Arrays.stream(t.getArgs()).map(a -> a instanceof Component c ? english(c) : a).toArray();
            line = lang.get(t.getKey()).getAsString().formatted(args);
        } else line = assertInstanceOf(PlainTextContents.class, component.getContents()).text();
        for (var next : component.getSiblings()) line += english(next);
        return line.toLowerCase(Locale.ROOT);
    }

    private static GuideFolio.Plate page(ItemStack book, String id) {
        var before = book.copy();
        var folio = GuideFolio.open(book);
        assertTrue(ItemStack.matches(before, book));
        return folio.minerals().stream().filter(p -> p.key().equals(id)).findFirst().orElseThrow();
    }

    // Ordinary vanilla materials are public. Their masked flakes and nuggets are separate cases.
    private static String specimen(String key) {
        return switch (key) {
            case "coal", "diamond", "emerald", "redstone", "lapis" -> null;
            case "gold" -> "gold (?:flake|nugget)";
            case "iron", "copper" -> key + " nugget";
            case "lead" -> "lead(?!-lined chest)";
            case "silver" -> "silver(?! blue| needles)";
            default -> key.replaceFirst("^raw_", "").replace('_', ' ');
        };
    }

    @Test void bareHostDescriptionsDoNotGiveAwayTheirOccupants() {
        var hosts = ProspectorGuide.FINDS.stream().flatMap(f -> f.hosts.stream()).distinct()
                .filter(ProspectorGuide::fieldRock).toList();
        assertEquals(8, hosts.size());
        for (var host : hosts) {
            String note = english(ProspectorGuide.rockNote(host));
            assertFalse(note.isBlank(), host.toString());
            for (String id : SampleCatalog.ids()) {
                String term = specimen(id);
                if (term != null) assertFalse(Pattern.compile("\\b" + term + "s?\\b").matcher(note).find(), note);
            }
        }
    }

    @Test void singleFindAndItsRockCannotIdentifyAnotherSampleInEitherReader() {
        var leaks = new ArrayList<String>();
        assertEquals(49, SampleCatalog.ids().size());
        for (var key : SampleCatalog.ids()) {
            var volume = reload(GuideDiscoveries.merge(plain(), Set.of(key)));
            var first = page(volume, key);
            assertEquals(SampleCatalog.name(key), first.name());
            assertNull(first.notes());
            for (var rock : first.rocks()) assertNull(SampleCatalog.family(rock), rock.toString());
            int stages = first.host() == null ? 1 : 2;
            for (int step = 0; step < stages; step++) {
                if (step == 1) volume = reload(ProspectorGuide.examine(null, first.rocks().getFirst(), volume).replacement());
                var plate = page(volume, key);
                assertEquals(step == 1, plate.matched());
                assertTrue(GuideFolio.open(volume).pairs().isEmpty());
                var gui = String.join(" ", english(plate.name()), english(plate.field()),
                        english(plate.host()), english(plate.notes()));
                var pages = volume.get(DataComponents.WRITTEN_BOOK_CONTENT).pages();
                var paper = english(pages.getFirst().raw()) + " " + english(pages.getLast().raw());
                for (var other : SampleCatalog.ids()) {
                    String term = specimen(other);
                    if (term == null || key.equals(other)) continue;
                    var name = Pattern.compile("\\b" + term + "s?\\b");
                    String at = key + (step == 0 ? "" : "+host") + " names " + other;
                    if (name.matcher(gui).find()) leaks.add("folio " + at);
                    if (name.matcher(paper).find()) leaks.add("page " + at);
                }
            }
        }
        assertTrue(leaks.isEmpty(), () -> String.join(", ", leaks));
    }

    @Test void knowingAnIngredientInThisCopyRestoresTheActionButDoesNotEarnAPair() {
        var diamond = reload(GuideDiscoveries.merge(plain(), Set.of("diamond")));
        var elsewhere = reload(GuideDiscoveries.merge(diamond, Set.of("ruby")));
        var here = reload(GuideDiscoveries.merge(diamond, Set.of("garnet")));
        assertTrue(english(page(here, "diamond").field()).contains("garnet"));
        assertFalse(english(page(elsewhere, "diamond").field()).contains("garnet"));
        assertFalse(english(page(diamond, "diamond").field()).contains("garnet"));
        assertEquals(0, GuideFolio.open(here).compared());
        assertTrue(GuideFolio.open(here).pairs().isEmpty());
        var all = reload(GuideDiscoveries.merge(plain(), SampleCatalog.ids()));
        assertTrue(english(page(all, "silver").field()).contains("gold flake"));
        for (var entry : ProspectorGuide.ALL) {
            var checked = reload(ProspectorGuide.examine(null, entry.hosts.getFirst(), all).replacement());
            var notes = english(page(checked, entry.ore.id()).notes());
            if (entry == ProspectorGuide.Entry.COAL) assertTrue(notes.contains("amber"));
            for (var pair : ProspectorGuide.PAIRS) {
                if (pair.first() == entry || pair.second() == entry) {
                    var other = pair.first() == entry ? pair.second() : pair.first();
                    assertTrue(notes.contains(english(other.nameLabel())), notes);
                }
            }
        }
    }

    @Test void onlyTheVolumeWithCopperGetsTheExtraIronClue() {
        var iron = reload(GuideDiscoveries.merge(plain(), Set.of("iron")));
        var journal = reload(ProspectorGuide.examine(null, ProspectorGuide.Entry.IRON.hosts.getFirst(), iron).replacement());
        var found = reload(GuideDiscoveries.merge(journal.copy(), Set.of("copper")));
        for (var book : new ItemStack[]{journal, found}) {
            var note = english(page(book, "iron").notes());
            assertTrue(note.contains("jaspilite") && note.contains("skarn"), note);
            assertEquals(book == found, note.contains("copper"), note);
            assertTrue(GuideFolio.open(book).pairs().isEmpty());
        }
    }

    @Test void aCompletedPairCannotUnlockAnUnrelatedReference() {
        var book = GuideDiscoveries.merge(plain(), Set.of("lead", "zinc", "gold", "diamond"));
        for (var entry : new ProspectorGuide.Entry[]{ProspectorGuide.Entry.LEAD, ProspectorGuide.Entry.GOLD,
                ProspectorGuide.Entry.DIAMOND}) {
            book = reload(ProspectorGuide.examine(null, entry.hosts.getFirst(), book).replacement());
        }
        assertEquals(1, GuideFolio.open(book).pairs().size());
        assertTrue(english(page(book, "lead").notes()).contains("zinc"));
        assertFalse(english(page(book, "gold").notes()).contains("silver"));
        assertFalse(english(page(book, "diamond").notes()).contains("garnet"));
        var linked = reload(GuideDiscoveries.merge(book, Set.of("silver", "garnet")));
        assertTrue(english(page(linked, "gold").notes()).contains("silver"));
        assertTrue(english(page(linked, "diamond").notes()).contains("garnet"));
        assertEquals(1, GuideFolio.open(linked).pairs().size());
    }

    @Test void looseStoneCluesNeedBothRockMatchesInThisCopy() {
        var marble = ProspectorGuide.Entry.LAPIS.hosts.getFirst();
        assertTrue(ProspectorGuide.Entry.RUBY.hosts.contains(marble));
        for (var companion : new ProspectorGuide.Entry[]{ProspectorGuide.Entry.SAPPHIRE, ProspectorGuide.Entry.GARNET}) {
            boolean blue = companion == ProspectorGuide.Entry.SAPPHIRE;
            String first = blue ? "lapis" : "ruby";
            String second = companion.ore.id();
            var other = companion.hosts.getFirst();
            String clue = english(ProspectorGuide.text(blue ? "float.blue" : "float.red"));
            assertTrue(clue.contains("brick") && clue.contains(first + " in marble"));
            assertTrue(clue.contains(second + " in " + english(companion.hint())));
            for (boolean reverse : new boolean[]{false, true}) {
                var volume = reload(GuideDiscoveries.merge(plain(), Set.of(first, second)));
                var half = reload(ProspectorGuide.examine(null, reverse ? other : marble, volume).replacement());
                var before = page(half, reverse ? second : first).notes();
                assertFalse(english(before).contains(clue));
                assertNull(page(half, reverse ? first : second).notes());
                var both = reload(ProspectorGuide.examine(null, reverse ? marble : other, half).replacement());
                for (String id : Set.of(first, second)) {
                    var note = english(page(both, id).notes());
                    assertEquals(english(ProspectorGuide.text("match." + id)) + " " + clue, note);
                }
                assertTrue(GuideFolio.open(both).pairs().isEmpty());
                assertEquals(2, GuideFolio.open(both).compared());
                assertEquals(before, page(half, reverse ? second : first).notes());
            }
        }
    }

    @Test void sharedMarbleAndExistingRiverPairStayIndependentOfLooseStones() {
        var gems = GuideDiscoveries.merge(plain(), Set.of("ruby", "lapis", "sapphire", "garnet"));
        var marble = reload(ProspectorGuide.examine(null, ProspectorGuide.Entry.RUBY.hosts.getFirst(), gems).replacement());
        var red = english(ProspectorGuide.text("float.red"));
        var blue = english(ProspectorGuide.text("float.blue"));
        assertFalse(english(page(marble, "ruby").notes()).contains(red));
        assertFalse(english(page(marble, "lapis").notes()).contains(blue));
        var river = reload(ProspectorGuide.examine(null, ProspectorGuide.Entry.SAPPHIRE.hosts.getFirst(), marble).replacement());
        assertEquals(1, GuideFolio.open(river).pairs().size());
        assertTrue(english(page(river, "sapphire").notes()).endsWith(blue));
        assertFalse(english(page(river, "ruby").notes()).contains(red));
        var full = reload(ProspectorGuide.examine(null, ProspectorGuide.Entry.GARNET.hosts.getFirst(), river).replacement());
        assertEquals(GuideFolio.open(river).pairs().getFirst().page(), GuideFolio.open(full).pairs().getFirst().page());
        assertEquals(1, GuideFolio.open(full).pairs().size());
        for (var id : Set.of("ruby", "sapphire")) {
            assertEquals(english(ProspectorGuide.text("match." + id + ".linked")) + " " + (id.equals("ruby") ? red : blue),
                    english(page(full, id).notes()));
        }
    }

    @Test void chromiteSourceFluxAndByproductAreThreeIndependentRecords() {
        for (boolean flux : new boolean[]{false, true}) for (boolean product : new boolean[]{false, true}) {
            var book = GuideDiscoveries.merge(plain(), Set.of("raw_chromite"));
            if (flux) book = GuideDiscoveries.merge(book, Set.of("fluorite"));
            if (product) book = GuideDiscoveries.merge(book, Set.of("chromium_nugget"));
            var host = ProspectorGuide.Supplement.RAW_CHROMITE.hosts.getFirst();
            var checked = reload(ProspectorGuide.examine(null, host, book).replacement());
            var notes = english(page(checked, "raw_chromite").notes());
            assertEquals(flux, notes.contains("fluorite"), notes);
            assertEquals(product, notes.contains("chromium nugget"), notes);
            if (product) assertTrue(english(page(checked, "chromium_nugget").field()).contains("chromite"));
        }
    }
}
