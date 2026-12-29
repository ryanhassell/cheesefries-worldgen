package org.realisticworldgen.client;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.GuideFolio;
import org.realisticworldgen.client.ProspectorGuideScreen.Example;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.ProspectorGuideScreen.*;

final class GuideUsesTests {
    private static GuideFolio.Plate plate(String key, boolean matched, int order) {
        return new GuideFolio.Plate(key, Component.empty(), Component.empty(),
                order >= 0 ? Component.literal("greisen") : null,
                matched ? Component.empty() : null, List.of(), order);
    }

    private static GuideFolio book(GuideFolio.Plate... records) {
        return new GuideFolio(List.of(records), 49, 0, 43, List.of(), 6);
    }

    @Test void hideAllUsesOnBlankSlotsAndComparisons() {
        var selection = new GuideSelection(49, 6);
        var guide = book(plate("gallium_nugget", false, -1), plate("tin", true, 3));
        assertTrue(examples(book(), selection).isEmpty());
        for (int i = 2; i < guide.total(); i++) {
            selection.select(i);
            assertTrue(examples(guide, selection).isEmpty());
        }
        selection.show(true);
        for (int i = 0; i < guide.pairCount(); i++) {
            selection.select(i);
            assertTrue(examples(guide, selection).isEmpty());
        }
    }

    @Test void theActualPlateControlsTheExamples() {
        var selection = new GuideSelection(49, 6);
        var gallium = plate("gallium_nugget", false, -1);
        var tin = plate("tin", true, 3);
        var ore = plate("raw_bauxite", false, -1);
        assertTrue(examples(book(ore), selection).isEmpty());
        assertTrue(examples(book(plate("tin", false, 3)), selection).isEmpty());
        assertTrue(examples(book(plate("fluorite", true, 7)), selection).isEmpty());
        var guide = book(gallium, tin, ore);
        assertEquals(List.of(Example.SWITCH, Example.CELL), examples(guide, selection));
        assertNull(chartArea(guide, selection, false));
        assertEquals(List.of(Example.BRUSH), examples(book(tin), selection));
        selection.select(1);
        assertEquals(List.of(Example.BRUSH), examples(guide, selection));
        assertNotNull(chartArea(guide, selection, true));
        selection.select(2);
        assertTrue(examples(guide, selection).isEmpty());
        assertEquals(Identifier.parse("minecraft:brush"), Example.BRUSH.item);
        assertEquals(Identifier.parse("realistic_worldgen:gallium_switch"), Example.SWITCH.item);
        assertEquals(Identifier.parse("realistic_worldgen:gallium_solar_cell"), Example.CELL.item);
    }

    @Test void onlyMatchedTinGetsTheConditionalPocketNote() throws IOException {
        var selection = new GuideSelection(49, 6);
        var detail = Component.literal("Host clue.");
        var unmatched = examples(book(plate("tin", false, 3)), selection);
        assertSame(detail, useNote(unmatched, detail));
        var matched = examples(book(plate("tin", true, 3)), selection);
        String key = "gui.realistic_worldgen.notebook.use.pocket";
        assertEquals(detail.copy().append(" ").append(Component.translatable(key)), useNote(matched, detail));
        assertEquals("Host clue.", detail.getString());
        var file = Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        String note = JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                .get(key).getAsString().toLowerCase(Locale.ROOT);
        assertTrue(note.contains("if enabled") && note.contains("only in new terrain"));
        assertTrue(note.contains("brush") && note.contains("mining"));
        assertFalse(note.contains("/") || note.contains("new planets"));
    }

    @Test void doseRecipeRequiresBothTestedIngredientsInThisVolume() {
        var selection = new GuideSelection(49, 6);
        var uranium = plate("uranium", false, -1);
        var tin = plate("tin", false, 3);
        var gallium = plate("gallium_nugget", false, -1);
        var source = plate("raw_bauxite", false, -1);
        for (var incomplete : List.of(book(uranium), book(uranium, tin, source), book(uranium, gallium))) {
            var uses = examples(incomplete, selection);
            assertTrue(uses.isEmpty());
            assertNull(useNote(uses, null));
        }
        var full = book(tin, gallium, uranium);
        assertTrue(examples(full, selection).isEmpty());
        selection.select(1);
        String prefix = "gui.realistic_worldgen.notebook.use.";
        assertEquals(Component.translatable(prefix + "devices"), useNote(examples(full, selection), null));
        selection.select(2);
        assertNull(chartArea(full, selection, true));
        assertEquals(List.of(Example.THERMOMETER), examples(full, selection));
        assertEquals(Component.translatable(prefix + "fever_thermometer"), useNote(examples(full, selection), null));
        assertEquals(Component.translatable("tooltip.realistic_worldgen.fever_thermometer"), Example.THERMOMETER.tip());
        selection.show(true);
        assertTrue(examples(full, selection).isEmpty());
    }

    @Test void illustrationHitsStayClearOfTheSpecimenChartAndReturnLink() {
        var selection = new GuideSelection(49, 6);
        var tin = book(plate("tin", true, 3));
        for (boolean compact : List.of(false, true)) {
            for (var example : Example.values()) {
                var area = example.area(compact);
                int y = compact ? 49 : 56;
                assertEquals(y, area.cy());
                assertTrue(area.y() >= 32 && area.y() + 16 <= (compact ? 68 : 83));
                assertEquals(16, area.w());
                assertEquals(16, area.h());
                assertTrue(area.x() >= 173 && area.x() + 16 <= 295);
                for (int x = area.x(); x < area.x() + 16; x++) {
                    assertTrue(area.hit(x, y));
                    if (example == Example.BRUSH) {
                        assertFalse(atlasArea(compact).hit(x, y));
                        assertFalse(chartArea(tin, selection, compact).hit(x, y));
                        assertTrue(x < 208 || x >= 240);
                    } else {
                        assertTrue(x < 210 || x >= 258);
                    }
                }
            }
        }
    }
}
