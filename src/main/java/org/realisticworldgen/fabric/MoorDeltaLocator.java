package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import org.realisticworldgen.planet.PeatBogs;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Wetlands;
import org.realisticworldgen.planet.riverform.ChannelLayer;

import static org.realisticworldgen.fabric.PlanetSites.*;

/** Sparse candidate searches. Only the configured source can confirm a landing. */
enum MoorDeltaLocator implements Search {
    MOOR, DELTA, MALPAIS, BUBBLE;

    private static final Claim DISABLED = (x, y, z) -> false;

    Claim claim(Query q, BiomeSource source, Identifier id) {
        if (q.expired() || !(source instanceof PlanetBiomeSource planet)) return DISABLED;
        // Older presets already name these biomes without opting into their placement.
        boolean enabled = switch (this) {
            case MOOR -> planet.moorDeltaClaimsEnabled() && planet.hasHeatherMoor();
            case DELTA -> planet.moorDeltaClaimsEnabled() && planet.hasInlandDelta();
            case MALPAIS -> planet.malpaisClaimsEnabled();
            case BUBBLE -> planet.bubbleLakeClaimsEnabled();
        };
        if (!enabled) return DISABLED;
        var manager = new BiomeManager(planet.createResolver(null), BiomeManager.obfuscateSeed(q.model().seed));
        return new Claim() {
            public boolean at(int x, int y, int z) {
                return planet.getNoiseBiome(x, y, z, null).is(id);
            }
            @Override public boolean atBlock(int x, int y, int z) {
                return !q.expired() && Claim.super.atBlock(x, y, z)
                        && !q.expired() && manager.getBiome(x, y, z).is(id);
            }
        };
    }

    @Override public Result find(Query q) {
        if (q.expired()) return new Result(List.of(), null, 0, 0, false);
        if (q.claim() == null || q.claim() == DISABLED)
            return new Result(List.of(), "this source does not enable the habitat search", 0, 0, true);
        if (this == MALPAIS) return MalpaisLocator.find(q);
        if (this == BUBBLE) return BubbleLakes.find(q);
        var m = q.model();
        int origin = m.grid.cellAt(q.x(), q.z());
        double width = m.config.cellWidth();
        double slack = this == MOOR ? width * Math.sqrt(.5) + 4 : width * 3;
        return checkedCells((model, cell) -> cell == origin || candidate(model, cell),
                (query, cell) -> probe(query, cell, cell == origin, slack), slack, null,
                model -> "no suitable cells sampled").find(q);
    }

    private boolean candidate(PlanetModel m, int cell) {
        if (this == DELTA) {
            if (!m.rivers.contains(cell) || m.lakes.lake(cell) >= 0 || m.temperature(cell) <= 0
                    || m.relief(cell) >= 30) return false;
            int to = m.drainage.downstream(cell);
            return to >= 0 && m.drainage.closed(to);
        }
        if (m.height(cell) <= m.config.seaLevel() || m.relief(cell) < 35 || m.relief(cell) > 260) return false;
        var g = m.grid;
        int face = g.face(cell);
        double u = g.u(cell), v = g.v(cell);
        double rain = m.regionalMoisture(face, u, v, m.continental(cell));
        return rain >= .47 && rain <= PeatBogs.RAIN_FULL + .03
                && PeatBogs.band(m.ecoregions().thermal(face, u, v, m.height(cell))) > 0;
    }

    private List<Site> probe(Query q, int cell, boolean local, double slack) {
        var m = q.model();
        var points = new ArrayList<int[]>();
        if (this == MOOR) points.addAll(lattice(m, cell));
        else if (candidate(m, cell)) {
            // A cell-centre lattice misses thin banks. Follow the traced reach and
            // sample both sides in units of its width, starting at the channel edge.
            for (double t : new double[]{.25, .375, .5, .625, .75, .875, 1}) {
                if (q.expired()) return List.of();
                var a = m.rivers.point(cell, t - .02);
                var b = m.rivers.point(cell, Math.min(1, t + .02));
                var p = m.rivers.point(cell, t);
                var centre = m.grid.block(m.grid.face(cell), p.x(), p.z());
                banks(points, centre[0], centre[1], b.x() - a.x(), b.z() - a.z(), m.rivers.width(cell));
            }
        }
        // Check the repeated image that the player will actually receive. Zoom
        // near a biome boundary need not pick the same quart on another repeat.
        double[] origin = cellCentre(m, cell);
        var samples = new HashSet<Landing>();
        if (local) samples.add(new Landing((int)Math.floor(q.x()), (int)Math.floor(q.z())));
        for (int[] point : points) {
            int x = centre(point[0]), z = centre(point[1]);
            if (Math.hypot(x + .5 - origin[0], z + .5 - origin[1]) > slack) continue;
            double[] image = q.image(x + .5, z + .5);
            samples.add(new Landing((int)Math.floor(image[0]), (int)Math.floor(image[1])));
        }
        var sorted = new ArrayList<>(samples);
        sorted.sort(Comparator.comparingDouble((Landing s) -> q.distance(s.x + .5, s.z + .5))
                .thenComparingInt(Landing::x).thenComparingInt(Landing::z));
        for (var point : sorted) {
            if (q.expired()) break;
            int x = point.x, z = point.z;
            if (q.distance(x + .5, z + .5) > q.radius()) break;
            var s = m.column(x, z);
            if (Double.isFinite(s.water()) || s.height() <= m.config.seaLevel()
                    || s.wetland() >= Wetlands.BIOME_BAR) continue;
            if (this == MOOR) {
                if (!PeatBogs.ground(s, m.config.seaLevel())) continue;
            } else {
                if (s.channelDistance() < 1 || s.channelDistance() > 3) continue;
                long owner = m.channelOwner(x, z);
                if (owner == ChannelLayer.NO_OWNER || !candidate(m, ChannelLayer.reachOf(owner))) continue;
            }
            int y = s.top(m.config.seaLevel()) + 1;
            if (q.matches(x, y, z) && !q.expired())
                return List.of(new Site(x, y, z, this == MOOR ? "moor, modeled ground" : "delta bank, modeled ground"));
        }
        return List.of();
    }

    private record Landing(int x, int z) {}

    static void banks(List<int[]> points, double x, double z, double dx, double dz, double width) {
        double length = Math.hypot(dx, dz);
        if (length == 0) return;
        for (double scale : new double[]{1.05, 1.25, 1.5, 1.75, 2, 2.5, 3}) {
            double offset = scale * width / length;
            for (int side : new int[]{-1, 1})
                points.add(new int[]{(int)Math.floor(x - side * dz * offset), (int)Math.floor(z + side * dx * offset)});
        }
    }
}
