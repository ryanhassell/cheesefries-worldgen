package org.realisticworldgen.client;

import java.util.List;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.GuideFolio;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.GuideSelection.*;
import static org.realisticworldgen.client.ProspectorGuideScreen.chartArea;

final class GuideChartTests {
    private static GuideFolio.Plate page(int survey) {
        return new GuideFolio.Plate("sample", Component.empty(), Component.empty(), null, null, List.of(), survey);
    }

    @Test void aTrayPositionDoesNotIdentifyAnUnrecordedOrUnchartedFind() {
        var book = new GuideFolio(List.of(page(18), page(-1)), 49, 0, 43, List.of(), 6);
        var view = new GuideSelection(book.total(), book.pairCount());
        assertNotNull(chartArea(book, view, false));
        view.show(true);
        assertNull(chartArea(book, view, false));
        view.show(false);
        assertNotNull(chartArea(book, view, true));
        for (int slot = 1; slot < book.total(); slot++) {
            view.select(slot);
            assertNull(chartArea(book, view, true));
            assertNull(chartArea(book, view, false));
        }
    }

    @Test void mapReplacesOnlyTheRightRuleOnBothMounts() {
        var book = new GuideFolio(List.of(page(0)), 49, 0, 43, List.of(), 6);
        var view = new GuideSelection(book.total(), book.pairCount());
        for (boolean compact : List.of(true, false)) {
            var map = chartArea(book, view, compact);
            assertEquals(16, map.w());
            assertEquals(16, map.h());
            assertEquals(compact ? 49 : 56, map.cy());
            assertTrue(map.x() >= 265 && map.x() + map.w() <= 290);
            assertTrue(map.y() >= 32 && map.y() + map.h() <= (compact ? 68 : 83));
            assertTrue(map.hit(map.x(), map.y()));
            assertTrue(map.hit(map.x() + 15.9, map.y() + 15.9));
            assertFalse(map.hit(map.x() + 16, map.y()));
            assertFalse(map.hit(map.x(), map.y() + 16));
            for (int x = map.x(); x < map.x() + map.w(); x++) {
                for (int y = map.y(); y < map.y() + map.h(); y++) {
                    assertEquals(-1, view.hit(x, y));
                    for (var control : List.of(CLOSE, MINERALS, PAIRS, BACK, NEXT, PREVIOUS_LINE, NEXT_LINE))
                        assertFalse(control.hit(x, y));
                }
            }
        }
    }
}
