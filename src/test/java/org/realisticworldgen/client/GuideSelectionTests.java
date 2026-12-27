package org.realisticworldgen.client;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.GuideSelection.*;

final class GuideSelectionTests {
    @Test void mouseAndKeyboardVisitEverySpecimenOnce() {
        var view = new GuideSelection(46, 6);
        assertEquals(3, view.pages());
        assertFalse(view.turn(-1));
        var visited = new HashSet<Integer>();
        do {
            int spread = view.page();
            for (int i = view.start(); i < view.end(); i++) {
                var r = view.cell(i);
                assertEquals(i, view.hit(r.cx(), r.cy()));
                assertEquals(i, view.hit(r.x(), r.y()));
                assertEquals(-1, view.hit(r.x() + r.w(), r.y()));
                assertEquals(-1, view.hit(r.x(), r.y() + r.h()));
                assertTrue(visited.add(i));
                assertTrue(r.x() >= 12 && r.x() + r.w() <= 146);
                assertTrue(r.y() >= 63 && r.y() + r.h() <= BACK.y());
                view.select(i);
                assertEquals(spread, view.page());
            }
        } while (view.turn(1));
        assertEquals(46, visited.size());
        assertEquals(45, view.selected());
        assertFalse(view.move(4));
        assertEquals(-1, view.hit(93, 151));
        assertThrows(IndexOutOfBoundsException.class, () -> view.cell(46));
        assertTrue(view.turn(-1));
        assertEquals(16, view.selected());
        assertTrue(view.move(-1));
        assertEquals(0, view.page());
        assertEquals(15, view.selected());
    }

    @Test void pairTabKeepsTwoIndependentBookmarks() {
        var view = new GuideSelection(46, 6);
        assertTrue(view.select(32));
        assertTrue(view.show(true));
        assertEquals(0, view.selected());
        assertFalse(view.turn(1));
        assertEquals(2, view.columns());
        for (int i = 0; i < view.size(); i++) {
            var r = view.cell(i);
            assertEquals(i, view.hit(r.cx(), r.cy()));
        }
        view.move(view.columns());
        view.move(1);
        assertEquals(3, view.selected());
        assertTrue(view.show(false));
        assertEquals(32, view.selected());
        assertEquals(2, view.page());
        assertFalse(view.show(false));
        assertTrue(view.show(true));
        assertEquals(3, view.selected());
    }

    @Test void originalCanvasAndEnlargedClicksAgree() {
        for (int scale = 1; scale <= 4; scale++) {
            int x = (320 - WIDTH) * scale / 2, y = (240 - HEIGHT) * scale / 2;
            var view = new GuideSelection(46, 6);
            assertEquals(0, view.hit((43 * scale - x) / (double)scale, (81 * scale - y) / (double)scale));
            assertTrue(CLOSE.hit(CLOSE.cx(), CLOSE.cy()));
            assertFalse(MINERALS.hit(PAIRS.cx(), PAIRS.cy()));
            assertFalse(PAIRS.hit(MINERALS.cx(), MINERALS.cy()));
        }
    }
}
