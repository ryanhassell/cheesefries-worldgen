package org.realisticworldgen.client;

import java.util.List;
import java.util.Set;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.client.ProspectingSites.Site;
import org.realisticworldgen.fabric.GuideFolio;
import org.realisticworldgen.fabric.ProspectingLog;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.GuideSelection.*;
import static org.realisticworldgen.client.ProspectorGuideScreen.*;

class GuideRevisitTests {
    private static final String HERE = "minecraft:overworld", AWAY = "minecraft:the_nether";

    private static GuideFolio.Plate plate(String key, int survey) {
        return new GuideFolio.Plate(key, Component.empty(), Component.empty(), null, null, List.of(), survey);
    }

    private static ProspectingSites history() {
        return new ProspectingSites(new ProspectingLog(List.of(
                new ProspectingLog.Site("silver", HERE, 180, -360),
                new ProspectingLog.Site("iron", HERE, -37, 82),
                new ProspectingLog.Site("silver", HERE, -37, 82),
                new ProspectingLog.Site("silver", AWAY, 81, 190),
                new ProspectingLog.Site("ruby", HERE, 10, 5))));
    }

    @Test void aSharedBookDoesNotIdentifyAnUntestedFindOrGrantAnySite() {
        var book = new GuideFolio(List.of(plate("silver", 9), plate("kyanite", -1)), 49, 0, 43, List.of(), 6);
        var view = new GuideSelection(book.total(), book.pairCount());
        var log = history();
        assertNull(latestFind(book, view, HERE, List.of()));
        assertNull(latestFind(book, view, HERE, log.visible(Set.of("ruby"))));
        var visible = log.visible(Set.of("silver"));
        assertEquals(new Site("silver", HERE, -37, 82), latestFind(book, view, HERE, visible));
        assertEquals(new Site("silver", AWAY, 81, 190), latestFind(book, view, AWAY, visible));
        assertNull(latestFind(book, view, "minecraft:the_end", visible));
        assertNull(latestFind(book, view, HERE, log.visible(Set.of())));
        view.show(true);
        assertNull(latestFind(book, view, HERE, visible));
        view.show(false);
        view.select(1);
        assertNull(latestFind(book, view, HERE, List.of(new Site("kyanite", HERE, 3, 4))));
        for (int i = 2; i < book.total(); i++) {
            view.select(i);
            assertNull(latestFind(book, view, HERE, visible));
        }
    }

    @Test void selectingAnotherTrayKeepsItsPageAndUsesTheFilteredKeyNotTheSlot() {
        var plates = new java.util.ArrayList<GuideFolio.Plate>();
        for (int i = 0; i < 16; i++) plates.add(plate("other", i));
        plates.add(plate("ruby", 17));
        var book = new GuideFolio(List.copyOf(plates), 49, 0, 43, List.of(), 6);
        var view = new GuideSelection(book.total(), book.pairCount());
        view.turn(1);
        assertEquals(new Site("ruby", HERE, 10, 5), latestFind(book, view, HERE, history().visible(Set.of("ruby"))));
        assertEquals(16, view.selected());
        assertEquals(1, view.page());
        assertFalse(view.pairs());
        var iron = new GuideFolio(List.of(plate("iron", 1)), 49, 0, 43, List.of(), 6);
        view.select(0);
        assertEquals("iron", latestFind(iron, view, HERE, history().visible(Set.of())).ore());
    }

    @Test void overlappingSealsFavorOnlyAStillVisiblePersonalFindWithoutCreatingAChart() {
        var log = history();
        var visible = log.visible(Set.of("silver"));
        for (boolean wrapped : List.of(false, true)) {
            var camera = new MapCamera(wrapped ? MapProjection.wrapped(4096) : MapProjection.bounded(4096));
            camera.setMode(MapCamera.Mode.REGION, false);
            var ink = new AtlasMinerals();
            assertFalse(ink.centerFind(camera, HERE, () -> fail("ordinary Atlas")));
            assertSame(visible, ink.prioritize(visible));
            var target = visible.get(2);
            ink.revisit(target);
            assertTrue(ink.centerFind(camera, HERE, () -> visible));
            assertEquals(-36.5, camera.centerX());
            assertEquals(82.5, camera.centerZ());
            assertFalse(ink.hasCharts());
            assertNull(ink.nextChart(HERE, false));
            var order = ink.prioritize(visible);
            assertEquals(List.of(target, visible.getFirst(), visible.get(1), visible.get(3), visible.get(4)), order);
            assertSame(order, ink.prioritize(visible));
            assertEquals(180, visible.getFirst().x());
            var hidden = log.visible(Set.of());
            assertSame(hidden, ink.prioritize(hidden));
            assertSame(visible, ink.prioritize(visible));
            ink.revisit(target);
            assertFalse(ink.centerFind(camera, HERE, () -> hidden));
            ink.revisit(target);
            assertFalse(ink.centerFind(camera, AWAY, () -> visible));
            ink.revisit(hidden.get(2));
            assertFalse(ink.centerFind(camera, HERE, () -> hidden));
        }
    }

    @Test void theLeftAtlasLinkClearsBothSpecimenMountsAndTheChartTip() {
        var book = new GuideFolio(List.of(plate("iron", 1)), 49, 0, 43, List.of(), 6);
        var view = new GuideSelection(book.total(), book.pairCount());
        for (boolean compact : List.of(true, false)) {
            var atlas = atlasArea(compact);
            var chart = chartArea(book, view, compact);
            assertEquals(chart.cy(), atlas.cy());
            assertTrue(atlas.x() >= 173 && atlas.x() + atlas.w() <= 234 - (compact ? 16 : 24));
            assertTrue(atlas.y() >= 32 && atlas.y() + atlas.h() <= (compact ? 68 : 83));
            for (int x = atlas.x(); x < atlas.x() + atlas.w(); x++) {
                for (int y = atlas.y(); y < atlas.y() + atlas.h(); y++) {
                    assertTrue(atlas.hit(x + .5, y + .5));
                    assertEquals(-1, view.hit(x, y));
                    for (var other : List.of(chart, CLOSE, MINERALS, PAIRS, BACK, NEXT, PREVIOUS_LINE, NEXT_LINE))
                        assertFalse(other.hit(x, y));
                }
            }
        }
    }
}
