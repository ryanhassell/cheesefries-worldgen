package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.client.GuideSelection.Rect;

/** Panels from the guide's own texture sheets. Fittings stay at their native pixel size. */
final class GuideBinding {
    private GuideBinding() {}

    private static Identifier texture(String name) {
        return Identifier.fromNamespaceAndPath("realistic_worldgen", "textures/gui/prospector/folio_" + name + ".png");
    }

    private record Sheet(Identifier id, int width, int height, int col, int row, int side, int cap) {
        void panel(GuiGraphicsExtractor g, int u, int v, Rect rect) {
            int x = rect.x(), y = rect.y(), w = rect.w(), h = rect.h();
            for (int j = 0; j < 3; j++) {
                int dy = j == 0 ? 0 : j == 1 ? cap : h - cap;
                int sy = j == 0 ? 0 : j == 1 ? cap : row - cap;
                for (int i = 0; i < 3; i++) {
                    int dx = i == 0 ? 0 : i == 1 ? side : w - side;
                    int sx = i == 0 ? 0 : i == 1 ? side : col - side;
                    g.blit(GuiPipeline.TEXTURED, id, x + dx, y + dy, u + sx, v + sy,
                            i == 1 ? w - 2 * side : side, j == 1 ? h - 2 * cap : cap,
                            i == 1 ? col - 2 * side : side, j == 1 ? row - 2 * cap : cap,
                            width, height);
                }
            }
        }
    }

    private static final Sheet CASE = new Sheet(texture("case"), 32, 32, 32, 32, 12, 12);
    private static final Sheet LEAF = new Sheet(texture("leaf"), 32, 32, 32, 32, 12, 12);
    private static final Sheet SPINE = new Sheet(texture("spine"), 16, 44, 16, 44, 7, 16);
    private static final Sheet SLOT = new Sheet(texture("slot"), 34, 34, 17, 17, 5, 5);
    private static final Sheet TAB = new Sheet(texture("tab"), 19, 48, 19, 16, 7, 7);
    private static final Identifier CLOSE = texture("close"), OUTCROP = texture("outcrop");

    static void spread(GuiGraphicsExtractor g, boolean closeHot) {
        int h = GuideSelection.HEIGHT;
        CASE.panel(g, 0, 0, new Rect(0, 0, 158, h));
        LEAF.panel(g, 0, 0, new Rect(154, 0, 158, h));
        SPINE.panel(g, 0, 0, new Rect(148, 0, 16, h));
        var tab = GuideSelection.CLOSE;
        g.blit(GuiPipeline.TEXTURED, CLOSE, tab.x(), tab.y() + (closeHot ? 2 : 0), 0, 0, 16, 20, 16, 20);
    }

    static void outcrop(GuiGraphicsExtractor g, int x, int y) {
        g.blit(GuiPipeline.TEXTURED, OUTCROP, x, y, 0, 0, 56, 20, 56, 20);
    }

    static void cell(GuiGraphicsExtractor g, Rect rect, boolean recorded, boolean chosen, boolean hot) {
        int state = hot ? 2 : chosen ? 1 : recorded ? 0 : 3;
        SLOT.panel(g, (state & 1) * 17, (state >> 1) * 17, rect);
    }

    static void tab(GuiGraphicsExtractor g, Rect rect, boolean chosen, boolean hot) {
        TAB.panel(g, 0, (chosen ? 1 : hot ? 2 : 0) * 16, rect);
    }
}
