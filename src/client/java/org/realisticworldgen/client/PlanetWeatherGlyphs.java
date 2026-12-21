package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.realisticworldgen.fabric.AtmosphereMapPackets.Storm;
import org.realisticworldgen.planet.atmosphere.AtmosphereReadout;
import org.realisticworldgen.planet.atmosphere.VortexRec;

import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

/** Small, unscaled map marks. Kinds 0 through 4 follow ConvectiveCell.Kind. Vortices have their own marks. */
final class PlanetWeatherGlyphs {
    private static final int INK = 0xff10182c;

    private PlanetWeatherGlyphs() {}

    static String label(Storm s) {
        if (!s.vortex()) return name(s.kind()) + "  " + Math.round(Math.hypot(s.vx(), s.vz())) + " m/s";
        String type = switch (s.kind()) {
            case CYCLONE -> {
                int category = AtmosphereReadout.category(s.strength());
                yield category > 0 ? "Hurricane " + category : AtmosphereReadout.cycloneClass(s.strength());
            }
            case WATERSPOUT -> "Waterspout";
            default -> switch (s.age()) {
                case VortexRec.KIND_LANDSPOUT -> "Landspout";
                case VortexRec.KIND_BAND_TORNADO -> "Band tornado";
                default -> "Tornado";
            };
        };
        return type + "  " + s.strength() + " m/s";
    }

    static String name(int kind) {
        return switch (kind) {
            case 0 -> "Shower";
            case 1 -> "Thunderstorm";
            case 2 -> "Supercell";
            case 3 -> "Snow squall";
            case 4 -> "Commanded storm";
            default -> "Storm";
        };
    }

    static void draw(GuiGraphicsExtractor g, int x, int y, int kind, boolean flash) {
        // All marks share a 13 by 13 footprint. A flash changes the highlights without moving the mark.
        x -= 6;
        y -= 6;
        int white = flash ? 0xffffffff : 0xfff1fbff;
        int ice = flash ? 0xffd2faff : 0xff90d3fb;
        switch (kind) {
            case CYCLONE -> hurricane(g, x, y);
            case TORNADO, WATERSPOUT -> funnel(g, x, y, kind == WATERSPOUT ? 0xff52f0ff : 0xffff815a);
            case 1 -> bolt(g, x, y, flash ? 0xffffffff : 0xfffff58a, flash ? 0xfffff78a : 0xffffad37);
            case 2 -> spiral(g, x, y, flash ? 0xffffffff : 0xffffe3ad, flash ? 0xffffc05c : 0xffff7778);
            case 3 -> flake(g, x, y, white, ice);
            case 4 -> {
                int star = flash ? 0xfffff694 : 0xffd398ff;
                cloud(g, x, y, white, star);
                g.fill(x+4,y+7,x+9,y+8,INK);
                g.fill(x+2,y+8,x+11,y+11,INK);
                g.fill(x+5,y+11,x+8,y+13,INK);
                g.fill(x+6,y+7,x+7,y+12,star);
                g.fill(x+5,y+8,x+8,y+11,star);
                g.fill(x+3,y+9,x+10,y+10,star);
                g.fill(x+5,y+9,x+8,y+10,white);
            }
            default -> {
                cloud(g, x, y, white, ice);
                int rain = flash ? 0xfffff797 : 0xff58bdff;
                for (int i = 1; i <= 9; i += 4) {
                    int end = i == 5 ? 13 : 11;
                    g.fill(x+i,y+7,x+i+3,y+end,INK);
                    g.fill(x+i+1,y+(i == 5 ? 8 : 7),x+i+2,y+end-1,rain);
                }
            }
        }
    }

    private static void cloud(GuiGraphicsExtractor g, int x, int y, int light, int shade) {
        g.fill(x+4,y,x+9,y+3,INK);
        g.fill(x+1,y+2,x+12,y+7,INK);
        g.fill(x,y+3,x+13,y+6,INK);
        g.fill(x+2,y+3,x+11,y+6,shade);
        g.fill(x+1,y+4,x+12,y+5,shade);
        g.fill(x+5,y+1,x+8,y+3,light);
        g.fill(x+2,y+3,x+7,y+4,light);
    }

    private static void hurricane(GuiGraphicsExtractor g, int x, int y) {
        // Opposed curved arms around a dark eye, distinct from the supercell spiral.
        for (int dir = -1; dir <= 1; dir += 2) {
            int cx = x + 6, cy = y + 6;
            for (int layer = 0; layer < 2; layer++) {
                int edge = 1 - layer, color = layer == 0 ? INK : 0xffff5184;
                for (int row = 0; row < 6; row++) {
                    int l = row == 5 ? -1 : row == 4 ? -3 : -4;
                    int r = row < 2 ? -2 : row == 2 ? 1 : row == 3 ? 2 : row == 4 ? 3 : 4;
                    int yy = cy - dir * row;
                    g.fill(cx + Math.min(dir*l,dir*r) - edge, yy - edge,
                            cx + Math.max(dir*l,dir*r) + 1 + edge, yy + 1 + edge, color);
                }
            }
        }
        g.fill(x+4,y+4,x+9,y+9,0xfffff5ef);
        g.fill(x+5,y+5,x+8,y+8,INK);
    }

    private static void funnel(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x,y,x+13,y+4,INK);
        g.fill(x+1,y+4,x+11,y+7,INK);
        g.fill(x+4,y+7,x+10,y+10,INK);
        g.fill(x+3,y+10,x+8,y+13,INK);
        g.fill(x+1,y+1,x+12,y+3,0xfffffcf4);
        g.fill(x+2,y+4,x+10,y+6,color);
        g.fill(x+5,y+7,x+9,y+9,color);
        g.fill(x+5,y+9,x+7,y+11,color);
        g.fill(x+4,y+11,x+6,y+12,color);
    }

    private static void bolt(GuiGraphicsExtractor g, int x, int y, int light, int shade) {
        g.fill(x+5,y,x+11,y+3,INK);
        g.fill(x+4,y+2,x+10,y+4,INK);
        g.fill(x+3,y+4,x+12,y+7,INK);
        g.fill(x+2,y+6,x+11,y+8,INK);
        g.fill(x+5,y+8,x+10,y+9,INK);
        g.fill(x+5,y+9,x+9,y+10,INK);
        g.fill(x+4,y+10,x+8,y+12,INK);
        g.fill(x+4,y+12,x+7,y+13,INK);
        g.fill(x+6,y+1,x+10,y+2,light);
        g.fill(x+6,y+2,x+9,y+3,light);
        g.fill(x+5,y+3,x+8,y+5,light);
        g.fill(x+4,y+5,x+11,y+6,shade);
        g.fill(x+4,y+6,x+10,y+7,shade);
        g.fill(x+4,y+5,x+10,y+6,light);
        g.fill(x+4,y+6,x+9,y+7,light);
        g.fill(x+7,y+7,x+9,y+8,shade);
        g.fill(x+7,y+7,x+8,y+9,light);
        g.fill(x+6,y+9,x+7,y+11,shade);
        g.fill(x+5,y+11,x+6,y+12,shade);
    }

    private static void spiral(GuiGraphicsExtractor g, int x, int y, int light, int shade) {
        g.fill(x+5,y,x+11,y+3,INK);
        g.fill(x+3,y+1,x+6,y+3,INK);
        g.fill(x+2,y+2,x+11,y+11,INK);
        g.fill(x+1,y+3,x+11,y+9,INK);
        g.fill(x+2,y+4,x+12,y+10,INK);
        g.fill(x+2,y+11,x+10,y+12,INK);
        g.fill(x+2,y+12,x+8,y+13,INK);
        g.fill(x+6,y+1,x+10,y+2,light);
        g.fill(x+4,y+2,x+7,y+3,light);
        g.fill(x+3,y+3,x+5,y+4,light);
        g.fill(x+2,y+4,x+4,y+6,light);
        g.fill(x+3,y+5,x+5,y+7,light);
        g.fill(x+2,y+7,x+4,y+8,light);
        g.fill(x+3,y+8,x+4,y+9,light);
        g.fill(x+5,y+4,x+9,y+5,light);
        g.fill(x+8,y+5,x+9,y+6,light);
        g.fill(x+9,y+4,x+10,y+8,shade);
        g.fill(x+10,y+5,x+11,y+6,shade);
        g.fill(x+8,y+6,x+9,y+8,shade);
        g.fill(x+9,y+7,x+11,y+9,shade);
        g.fill(x+4,y+7,x+5,y+8,shade);
        g.fill(x+4,y+8,x+8,y+9,shade);
        g.fill(x+8,y+9,x+10,y+10,shade);
        g.fill(x+6,y+10,x+9,y+11,shade);
        g.fill(x+3,y+11,x+7,y+12,shade);
    }

    private static void flake(GuiGraphicsExtractor g, int x, int y, int light, int ice) {
        g.fill(x+5,y,x+8,y+13,INK);
        g.fill(x,y+5,x+13,y+8,INK);
        g.fill(x+2,y+2,x+11,y+11,INK);
        for (int dx = 1; dx <= 9; dx += 8) {
            g.fill(x+dx,y+1,x+dx+3,y+4,INK);
            g.fill(x+dx,y+9,x+dx+3,y+12,INK);
            g.fill(x+dx+1,y+2,x+dx+2,y+3,ice);
            g.fill(x+dx+1,y+10,x+dx+2,y+11,ice);
        }
        g.fill(x+3,y+3,x+4,y+4,ice);
        g.fill(x+9,y+3,x+10,y+4,ice);
        g.fill(x+3,y+9,x+4,y+10,ice);
        g.fill(x+9,y+9,x+10,y+10,ice);
        g.fill(x+4,y+4,x+5,y+9,ice);
        g.fill(x+8,y+4,x+9,y+9,ice);
        g.fill(x+6,y+1,x+7,y+12,light);
        g.fill(x+1,y+6,x+12,y+7,light);
    }
}
