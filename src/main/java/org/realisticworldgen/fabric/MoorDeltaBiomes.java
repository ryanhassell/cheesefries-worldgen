package org.realisticworldgen.fabric;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.riverform.ChannelLayer;

/** Surface-only biome selection. Reads the finished terrain, never changes it. */
final class MoorDeltaBiomes {
    private MoorDeltaBiomes() {}

    static boolean moor(PlanetModel p, int x, int z, PlanetModel.Sample s) {
        if (!PeatBogs.ground(s, p.config.seaLevel())) return false;
        var point = p.grid.facePoint(x, z);
        int face = point.face();
        double u = point.u(), v = point.v();
        double relief = p.reliefAt(face, u, v);
        if (relief < 40 || relief > 250) return false;
        double rain = p.regionalMoisture(face, u, v, s.continental());
        if (rain < .50 || rain > PeatBogs.RAIN_FULL) return false;
        double thermal = p.ecoregions().thermal(face, u, v, s.height());
        if (PeatBogs.band(thermal) <= 0) return false;
        var rock = p.lithology.unit(x, z, Math.floor(s.height()));
        if (rock != Lithology.Unit.GRANITE && rock != Lithology.Unit.GNEISS
                && rock != Lithology.Unit.SANDSTONE) return false;
        if (Pressure.of(p).landness(face, u, v) >= .75) return false;
        double aspect = p.ecoregions().aspect(face, u, v, x, z, s.height());
        double above = s.height() - p.ecoregions().treeline(face, u, v, s, thermal, aspect);
        return above <= 60 && (above >= -150 || Winds.speed(p, face, u, v) >= 5);
    }

    // Only the low dry banks of the existing terminal reach. The main channel,
    // salt flats, receiving lake and its soda shore retain their own palettes.
    static boolean delta(PlanetModel p, int x, int z, PlanetModel.Sample s) {
        if (s.temperature() <= 0 || s.channelDistance() > 3 || s.channelDistance() < 1
                || Double.isFinite(s.water()) || s.sediment() == Sediment.EVAPORITE
                || s.wetland() >= Wetlands.BIOME_BAR) return false;
        long owner = p.channelOwner(x, z);
        if (owner == ChannelLayer.NO_OWNER) return false;
        int reach = ChannelLayer.reachOf(owner);
        int to = p.drainage.downstream(reach);
        if (to < 0 || !p.drainage.closed(to) || p.drainage.closed(reach)) return false;
        int lake = p.lakes.lake(to);
        if (lake < 0) return false;
        double level = p.lakes.lakes().get(lake).level();
        if (s.height() < level || s.height() > level + 5) return false;
        return p.deriveOnce(Mouths.class, () -> new Mouths(p)).sites.get(reach)
                && p.sodaLakes().claimant(s, x, z) < 0;
    }

    // The inner three quarters of the channel keep the river biome. Only give a
    // shallow wading margin to a nearby dry delta bank on this same terminal reach.
    static boolean shallows(PlanetModel p, int x, int y, int z) {
        var s = p.column(x, z);
        if (!shallowWater(s, p.config.seaLevel(), y)) return false;
        long owner = p.channelOwner(x, z);
        if (owner == ChannelLayer.NO_OWNER || org.realisticworldgen.planet.riverform.RiverFeatures.isRill(owner))
            return false;
        int reach = ChannelLayer.reachOf(owner);
        int to = p.drainage.downstream(reach);
        if (to < 0 || !p.drainage.closed(to) || !p.deriveOnce(Mouths.class, () -> new Mouths(p)).sites.get(reach)
                || p.sodaLakes().claimant(s, x, z) >= 0) return false;
        // Three quart steps at most. No search on ordinary river reaches.
        for (int d = 4; d <= 12; d += 4) {
            if (bank(p, reach, x + d, z) || bank(p, reach, x - d, z)
                    || bank(p, reach, x, z + d) || bank(p, reach, x, z - d)) return true;
        }
        return false;
    }

    static boolean shallowWater(PlanetModel.Sample s, int sea, int y) {
        if (s.channelDistance() < .75 || s.channelDistance() >= 1 || s.temperature() <= 0
                || s.sediment() == Sediment.EVAPORITE || s.wetland() >= Wetlands.BIOME_BAR
                || !(s.water() > sea && s.water() == s.riverWater())) return false;
        int bed = s.top(sea), surface = (int) Math.floor(s.water());
        return surface - bed >= 2 && surface - bed <= 4 && y >= bed && y <= surface + 1;
    }

    private static boolean bank(PlanetModel p, int reach, int x, int z) {
        long owner = p.channelOwner(x, z);
        return owner != ChannelLayer.NO_OWNER && ChannelLayer.reachOf(owner) == reach && delta(p, x, z, p.column(x, z));
    }

    static boolean basinFloor(double warmth, double relief, double grade) {
        return warmth > 0 && relief < 30 && grade < .004;
    }

    private static final class Mouths {
        final BitSet sites = new BitSet();

        Mouths(PlanetModel p) {
            // ClosedBasins already applies the arid-climate and no-spill gates.
            var d = p.drainage;
            var r = p.rivers;
            var mouths = new ArrayList<Integer>();
            for (int i = 0; i < p.grid.count; i++) {
                if (!r.contains(i) || p.lakes.lake(i) >= 0) continue;
                int to = d.downstream(i);
                if (to >= 0 && d.closed(to)) mouths.add(i);
            }
            mouths.sort(Comparator.comparingDouble(d::accumulation).reversed());
            for (int j = 0; j * 4 < mouths.size(); j++) {
                int i = mouths.get(j);
                // The last quarter of the reach must flatten onto the basin floor.
                double grade = Math.abs(r.grade(i, .75) - r.grade(i, 1)) / (.25 * r.reachLength(i));
                if (basinFloor(p.temperature(i), p.relief(i), grade) && meanRain(p, i) >= .50) sites.set(i);
            }
        }
    }

    private static double meanRain(PlanetModel p, int mouth) {
        var pending = new ArrayDeque<Integer>();
        var seen = new BitSet();
        pending.add(mouth);
        seen.set(mouth);
        double rain = 0;
        int cells = 0;
        while (!pending.isEmpty()) {
            int i = pending.remove();
            rain += p.moisture(i);
            cells++;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int upstream = p.grid.neighbor(i, dx, dz);
                if (p.drainage.downstream(upstream) != i || p.drainage.closed(upstream)
                        || seen.get(upstream)) continue;
                seen.set(upstream);
                pending.add(upstream);
            }
        }
        return rain / cells;
    }
}
