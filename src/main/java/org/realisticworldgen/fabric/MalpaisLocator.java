package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.realisticworldgen.planet.Volcanoes;

import static org.realisticworldgen.fabric.PlanetSites.*;

/** One sampled landing per edifice. Only the biome source can confirm the split. */
final class MalpaisLocator {
    private MalpaisLocator() {}

    static Result find(Query q) {
        return checkedSites(m -> m.volcanoes.edifices().stream()
                        .filter(e -> e.kind() == Volcanoes.Kind.FIELD || e.kind() == Volcanoes.Kind.SHIELD)
                        .toList(),
                (m, e) -> new double[]{e.x(), e.z()}, MalpaisLocator::probe, VOLCANO_REACH,
                m -> "no rift fields or shield volcanoes").find(q);
    }

    private record Point(int x, int z, double distance) {}

    private static List<Site> probe(Query q, Volcanoes.Edifice e) {
        var m = q.model();
        var points = new ArrayList<Point>();
        var origin = q.image(e.x(), e.z());
        if (Math.hypot(q.x() - origin[0], q.z() - origin[1]) > e.reach() + q.radius()) return List.of();
        int localX = (int)Math.floor(q.x() - origin[0] + e.x());
        int localZ = (int)Math.floor(q.z() - origin[1] + e.z());
        points.add(new Point(localX, localZ, q.distance(localX + .5, localZ + .5)));
        // Sample along the field's strike or around a shield's outer flow skirt.
        boolean field = e.kind() == Volcanoes.Kind.FIELD;
        double c = Math.cos(e.bearing()), s = Math.sin(e.bearing());
        for (int i = 0; i < (field ? 35 : 48); i++) {
            if (q.expired()) return List.of();
            double angle = i * Math.PI / 24;
            double a = (field ? (i % 7 - 3) * .28 : 1.03 * Math.cos(angle)) * e.radius();
            double b = (field ? (i / 7 - 2) * .37 : 1.03 * Math.sin(angle)) * e.radius() * e.elongation();
            int x = centre((int)Math.floor(e.x() + a * c - b * s));
            int z = centre((int)Math.floor(e.z() + a * s + b * c));
            double d = q.distance(x + .5, z + .5);
            if (d <= q.radius()) points.add(new Point(x, z, d));
        }
        points.sort(Comparator.comparingDouble(Point::distance));
        for (var point : points) {
            if (q.expired() || point.distance() > q.radius()) break;
            int bx = point.x(), bz = point.z();
            // Validate geology on the canonical image, and both biome lookups
            // on the actual repeat the player would visit.
            var place = m.volcanoes.place(bx, bz);
            if (place == null || place.edifice().id() != e.id()
                    || !Malpais.plain(place.part(), e.kind(), place.t(), e.silica())) continue;
            var sample = m.column(bx, bz);
            if (!Malpais.claims(m, bx, bz, sample)) continue;
            int y = sample.top(m.config.seaLevel()) + 1;
            var image = q.image(bx + .5, bz + .5);
            int x = (int)Math.floor(image[0]), z = (int)Math.floor(image[1]);
            if (q.matches(x, y, z) && !q.expired())
                return List.of(new Site(x, y, z, "young basalt flow, modeled ground"));
        }
        return List.of();
    }
}
