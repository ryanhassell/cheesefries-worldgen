package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.realisticworldgen.atlas.MapLabels;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.fabric.AtmosphereMapPackets.Storm;
import org.realisticworldgen.planet.atmosphere.AtmosphereReadout;
import org.realisticworldgen.planet.atmosphere.VortexRec;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;

import java.util.List;

import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

/** Small, unscaled map marks. Kinds 0 through 4 follow ConvectiveCell.Kind. Vortices have their own marks. */
final class PlanetWeatherGlyphs {
    private static final int INK = 0xff10182c;

    private PlanetWeatherGlyphs() {}

    // MapLabels treats unnamed anchors as obstacles. Use only marks actually drawn
    // this frame, including the final position of a displaced vortex callout.
    static void reserveLabels(List<MapLabels.Request> requests, int[] x, int[] y, int first, int count) {
        if (requests.isEmpty() || first == count) return;
        // Clear the 13 px icon and its rotating arrow. A waypoint inside that
        // square needs a larger gap or even the nearest side cannot fit a name.
        int radius = 12;
        for (int j = 0; j < requests.size(); j++) {
            var r = requests.get(j);
            int gap = r.markerRadius();
            long px = Math.round(r.x()), py = Math.round(r.y());
            for (int i = first; i < count; i++) {
                long distance = Math.max(Math.abs(px - x[i]), Math.abs(py - y[i]));
                if (distance < radius) gap = Math.max(gap, radius - (int) distance);
            }
            if (gap > r.markerRadius())
                requests.set(j, new MapLabels.Request(r.x(), r.y(), r.text(), r.shortText(), r.color(), r.priority(), gap));
        }
        for (int i = first; i < count; i++)
            requests.add(new MapLabels.Request(x[i], y[i], null, 0, 0, radius));
    }

    // Local GUI coordinates. A mark at the rim must not capture the side
    // panel or a pointer on the compass drawn over the weather.
    static boolean hit(double mx, double my, int size, int x, int y) {
        return mx >= 0 && my >= 0 && mx < size && my < size
                && x >= 0 && y >= 0 && x < size && y < size
                && !(mx >= size - 31 && mx < size - 4 && my >= 5 && my < 32)
                && Math.abs(mx - x) <= 9 && Math.abs(my - y) <= 9;
    }

    record Readout(String title, String intensity, String motion) {}

    // Vortex strength is peak wind. For a cell the same byte is logarithmic
    // core precipitation, in ledger mm per tick, including snow equivalent.
    static Readout readout(Storm s, double seconds) {
        String intensity;
        if (s.vortex()) {
            intensity = "Peak wind  " + s.strength() + " m/s";
        } else {
            double rate = FrameQuantizer.logValue(s.strength(), FrameQuantizer.RATE_X0)
                    * AtmosphereReadout.TICKS_PER_HOUR;
            intensity = "Core  " + (rate > 0 && rate < 1 ? "<1" : Long.toString(Math.round(rate))) + " mm/h";
        }
        return new Readout(title(s), intensity, motionLabel(s, seconds));
    }

    private static final String[] BEARINGS = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};

    private static String motionLabel(Storm s, double seconds) {
        // Compass bearings use world axes even when the map is upside down.
        // A held answer can zero velocity. Do not claim it is stationary.
        if (!(seconds < PlanetMapCloudOverlayPolicy.MAX_EXTRAPOLATION_SECONDS)) return "Track held";
        double speed = Math.hypot(s.vx(), s.vz());
        if (!(speed >= .5) || !Double.isFinite(speed)) return "No track shown";
        int octant = (int) Math.round(Math.atan2(s.vz(), s.vx()) * (4 / Math.PI)) & 7;
        long tenths = Math.round(speed * 10);
        String value = tenths % 10 == 0 ? Long.toString(tenths / 10) : Double.toString(tenths / 10.);
        return "Moves " + BEARINGS[octant] + "  " + value + " m/s";
    }

    private static String title(Storm s) {
        if (!s.vortex()) return name(s.kind());
        return switch (s.kind()) {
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

    static boolean severe(Storm s) {
        return s != null && (s.vortex() || s.kind() == 2); // Supercell
    }

    // Decoded positions can be a whole period away from their canonical coordinates.
    // Flat maps use the copy nearest the camera. On the globe an extra Z period
    // puts a mark at its antipode, so fold each point before projecting it.
    static double[] project(MapRaster.Camera cam, int size, double x, double z, double height) {
        if (cam.surface().latitudeLongitude()) {
            if (cam.surface().wrapsX() && cam.surface().wrapsZ()) {
                double cx = cam.regional() ? cam.centerX() : 0;
                double cz = cam.regional() ? cam.centerZ() : 0;
                x = cx + WrappedMap.offset(cam, x - cx);
                z = cz + WrappedMap.offset(cam, z - cz);
            } else {
                // The simulation keeps a halo of approaching or departing systems.
                double half = cam.side() * .5;
                if (x < -half || x >= half || z < -half || z >= half) return null;
            }
        }
        return WrappedMap.project(size, cam, x, z, height);
    }

    // Follow translation, never peak winds or the offset of a player callout. A flat
    // map already uses X/Z as screen axes, including on either side of the wrap.
    static double heading(MapRaster.Camera cam, int size, double x, double z, double[] pos,
                          double vx, double vz, double seconds) {
        if (!(seconds < PlanetMapCloudOverlayPolicy.MAX_EXTRAPOLATION_SECONDS) || pos[3] <= 0) return Double.NaN;
        double speed = Math.hypot(vx, vz);
        if (!(speed >= .5) || !Double.isFinite(speed)) return Double.NaN;
        if (cam.regional()) return Math.atan2(vz, vx);
        double step = Math.max(1, cam.span() * .001) / speed;
        var next = project(cam, size, x + vx * step, z + vz * step, cam.sea());
        if (next == null || next[3] <= 0) return Double.NaN;
        double dx = next[0] - pos[0], dy = next[1] - pos[1];
        if (dx * dx + dy * dy < 1e-8) return Double.NaN;
        // Keep the original limb and stationary checks. On a visible fold the
        // far end of that probe can be on another face, pointing back across
        // the current track. Show the direction of the next tick of travel.
        double tick = 1.0 / 20;
        if (step > tick) {
            var local = project(cam, size, x + vx * tick, z + vz * tick, cam.sea());
            if (local == null || local[3] <= 0) return Double.NaN;
            dx = local[0] - pos[0];
            dy = local[1] - pos[1];
        }
        return dx == 0 && dy == 0 ? Double.NaN : Math.atan2(dy, dx);
    }

    // One mark per moving system. Draw behind the symbol so diagonal arms cannot
    // paint over its corners. Keep the small cool pointer on ordinary systems.
    static void motion(GuiGraphicsExtractor g, int x, int y, double heading, boolean severe) {
        var pose = g.pose();
        pose.pushMatrix();
        if (severe) {
            pose.translate(x + .5f, y + .5f);
            pose.rotate((float) heading);
            // Ease outward at the diagonals to clear the square symbol.
            float extra = (float) (1 - Math.abs(Math.cos(2 * heading)));
            pose.translate(extra - .5f, -.5f);
            g.fill(6, -3, 9, 4, INK);
            g.fill(9, -2, 10, 3, INK);
            g.fill(10, -1, 11, 2, INK);
            g.fill(7, -2, 8, 0, 0xffffcf5c);
            g.fill(7, 1, 8, 3, 0xffffcf5c);
            g.fill(8, -1, 9, 2, 0xffffe691);
            g.fill(9, 0, 10, 1, 0xffffffff);
        } else {
            pose.translate(x, y);
            pose.rotate((float) heading);
            g.fill(7, -3, 9, 4, 0xee0b202c);
            g.fill(9, -2, 11, 3, 0xee0b202c);
            g.fill(8, -2, 9, 3, 0xffdef6ff);
            g.fill(9, -1, 10, 2, 0xffdef6ff);
        }
        pose.popMatrix();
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
            case 2 -> spiral(g, x, y, flash ? 0xffffffff : 0xffffe3ad, 0xffff7778);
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
