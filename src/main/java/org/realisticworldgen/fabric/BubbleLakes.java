package org.realisticworldgen.fabric;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import org.realisticworldgen.planet.*;

import static org.realisticworldgen.fabric.PlanetSites.*;

/** SB-BL1. One stable decision per spill basin. No dependence on today's weather or ice. */
final class BubbleLakes {
    private record Basin(int id, double x, double z, int level) {}
    private final List<Basin> basins;
    private final BitSet selected = new BitSet();
    private final BitSet levels = new BitSet();

    static BubbleLakes of(PlanetModel m) {
        var existing = m.derived(BubbleLakes.class);
        return existing != null ? existing : m.deriveOnce(BubbleLakes.class, () -> new BubbleLakes(m));
    }

    private BubbleLakes(PlanetModel m) {
        var g = m.grid;
        var lakes = m.lakes.lakes();
        int[] bottom = new int[lakes.size()];
        Arrays.fill(bottom, -1);
        var excluded = new BitSet();
        for (int cell = 0; cell < g.count; cell++) {
            int id = m.lakes.lake(cell);
            if (id < 0) continue;
            // Small inlets can share calm water. Refuse through-flowing trunks.
            if (m.drainage.closed(cell) || (m.rivers.contains(cell)
                    && "trunk".equals(m.drainage.dischargeClass(cell)))) excluded.set(id);
            if (bottom[id] < 0 || m.height(cell) < m.height(bottom[id])) bottom[id] = cell;
        }
        var found = new ArrayList<Basin>();
        // Each land cell drains into at most one first lake, so visited can be shared.
        var visited = new BitSet();
        for (var lake : lakes) {
            int id = lake.id(), b = bottom[id];
            if (b < 0 || excluded.get(id) || lake.outlet() < 0 || lake.level() <= m.config.seaLevel()) continue;
            double depth = lake.level() - m.height(b);
            if (depth <= 6 || m.sodaLakes().soda(id) || GlacialLakes.of(m).flourLake(id)) continue;
            var xy = g.block(g.face(b), g.x(b), g.z(b));
            // Correct the bed-cell temperature to the lake surface. Either hemisphere can freeze.
            double lapse = depth * PlanetModel.LAPSE_PER_METRE * SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
            double a = SurfaceMicroclimate.airCelsius(m, b, (long)(Year.TICKS * Year.WINTER)) - lapse;
            double d = SurfaceMicroclimate.airCelsius(m, b, (long)(Year.TICKS * Year.SUMMER)) - lapse;
            if (!seasonal(a, d, m.moisture(b), Winds.speed(m, xy[0], xy[1]))) continue;
            if (!organic(m, b, id, visited)) continue;
            selected.set(id);
            levels.set((int)lake.level());
            found.add(new Basin(id, xy[0], xy[1], (int)lake.level()));
        }
        basins = List.copyOf(found);
    }

    static boolean seasonal(double a, double b, double moisture, double wind) {
        return Math.min(a, b) < -2 && Math.max(a, b) > 0 && (moisture <= .55 || wind >= 5);
    }

    // Sample thawing ground within 1 km, then trace actual upstream land to the next
    // lake or divide. Use forest formation and peat potential as organic-input proxies.
    private static boolean organic(PlanetModel m, int bottom, int id, BitSet visited) {
        var g = m.grid;
        int radius = (int)(1000 / m.config.cellWidth());
        int step = Math.max(1, radius / 4);
        for (int dz = -radius; dz <= radius; dz += step) for (int dx = -radius; dx <= radius; dx += step) {
            if (dx * dx + dz * dz > radius * radius) continue;
            int cell = g.neighbor(bottom, dx, dz);
            if (m.lakes.lake(cell) < 0 && Thermokarst.potential(m, cell) >= .25) return true;
        }
        var queue = new ArrayDeque<Integer>();
        queue.add(bottom);
        visited.set(bottom);
        var eco = m.ecoregions();
        int land = 0, forest = 0;
        double peat = 0;
        while (!queue.isEmpty()) {
            int cell = queue.remove();
            boolean water = m.lakes.lake(cell) == id;
            if (!water) {
                land++;
                int face = g.face(cell);
                double u = g.u(cell), v = g.v(cell);
                var band = Ecoregions.band(eco.thermal(face, u, v, m.height(cell)));
                var pos = Ecoregions.position(eco.aridity(face, u, v, m.moisture(cell), m.continental(cell)));
                if (Ecoregions.lattice(band, pos).forest()) forest++;
                peat += PeatBogs.potential(m, cell);
            }
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int n = g.neighbor(cell, dx, dz);
                if (visited.get(n)) continue;
                int owner = m.lakes.lake(n);
                if (owner >= 0 ? !water || owner != id : m.drainage.downstream(n) != cell) continue;
                visited.set(n);
                queue.add(n);
            }
        }
        return land > 0 && Math.max(forest, peat) >= land * .25;
    }

    boolean claims(PlanetModel m, PlanetModel.Sample s, int x, int z) {
        // Most generic lakes can skip the ownership stencil on every vertical quart.
        if (!(s.water() > m.config.seaLevel()) || !levels.get((int)s.water())
                || s.channelDistance() < 1 || Double.isFinite(s.fallingWater())
                || Freezing.freezesMovingWater(s.temperature())) return false;
        int id = m.lakeAt(x, z, s.height());
        return id >= 0 && selected.get(id) && s.water() == m.lakes.lakes().get(id).level();
    }

    static Result find(Query q) {
        return PlanetSites.<Basin>checkedSites(m -> of(m).basins, (m, b) -> new double[]{b.x, b.z},
                BubbleLakes::probe, q.model().config.cellWidth() * .5 + 4,
                m -> "no qualifying seasonal freshwater lakes").find(q);
    }

    private static List<Site> probe(Query q, Basin basin) {
        var m = q.model();
        int y = basin.level + 1;
        double offset = .3 * m.config.cellWidth();
        Site nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (q.expired()) return List.of();
            var image = q.image(Math.floor(basin.x + dx * offset) + .5, Math.floor(basin.z + dz * offset) + .5);
            double distance = q.distance(image[0], image[1]);
            if (distance >= best || distance > q.radius()) continue;
            int x = (int)Math.floor(image[0]), z = (int)Math.floor(image[1]);
            var s = m.column(x, z);
            if (s.water() != basin.level || s.height() >= basin.level || s.channelDistance() < 1
                    || Double.isFinite(s.fallingWater()) || Freezing.freezesMovingWater(s.temperature())
                    || m.lakeAt(x, z, s.height()) != basin.id || !q.matches(x, y, z)) continue;
            nearest = new Site(x, y, z, "modeled lake surface, open water or ice");
            best = distance;
        }
        return nearest == null ? List.of() : List.of(nearest);
    }
}
