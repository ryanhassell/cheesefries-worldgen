package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CloudBase;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.map.CumulusShapes;

/**
 * A fair cumulus drawn from its kept shape (CLOUD-MAP.md 2.5, CM-4): one run {@code [0, n)} per {@code on} column of a
 * {@link CumulusShapes.Shape}, on the shape's level grid and flat base. It replaces {@link StyleAEnvelope.Cumulus} as the thing
 * that is meshed; the field's cumulus only gives the {@linkplain #targetOf target} the shape follows.
 */
final class CumulusShapeEnvelope extends StyleAEnvelope {
    private final double cx, cz, radius;
    private final int[] units;
    private final int i0, k0, ni, nk;

    private CumulusShapeEnvelope(CumulusShapes.Shape s, int[] units) {
        // A retained shape can move to a coarser level before its base height changes.
        // Snap both limits to the active packing grid, keeping its thickness intact.
        super(KIND_CUMULUS, s.level(), gridRound(s.baseY(), s.level()),
                gridRound(s.baseY(), s.level()) + s.maxUnits() * (double) CumulusShapes.UNIT + 8,
                s.i0() * StyleAMesher.cellSize(s.level()), s.k0() * StyleAMesher.cellSize(s.level()),
                (s.i0() + s.ni()) * StyleAMesher.cellSize(s.level()) - 1e-6,
                (s.k0() + s.nk()) * StyleAMesher.cellSize(s.level()) - 1e-6, CUMULUS_AMB_SCALE, CUMULUS_OCCLUSION, 0, 14, 1, 150);
        cx = s.cx();
        cz = s.cz();
        radius = s.radius();
        this.units = units;
        this.i0 = s.i0();
        this.k0 = s.k0();
        this.ni = s.ni();
        this.nk = s.nk();
    }

    /** The envelope of a kept shape, or null when it has no column on. */
    static StyleAEnvelope of(CumulusShapes.Shape s) {
        if (s.isEmpty()) {
            return null;
        }
        return new CumulusShapeEnvelope(s, s.unitsCopy()).build();
    }

    /** What the field says this cumulus is: the columns of its envelope (null envelope or no column: null). */
    static CumulusShapes.Target targetOf(StyleAEnvelope e, CumulusInstance cloud) {
        if (e == null) {
            return null;
        }
        int per = (int) Math.round(e.layer / CumulusShapes.UNIT);
        int[] u = new int[e.gridNi() * e.gridNk()];
        boolean any = false;
        for (int a = 0; a < e.gridNi(); a++) {
            for (int b = 0; b < e.gridNk(); b++) {
                int[] sp = e.spans(e.gridI0() + a, e.gridK0() + b);
                if (sp.length >= 2 && sp[1] > sp[0]) {
                    u[a * e.gridNk() + b] = (sp[1] - sp[0]) * per;
                    any = true;
                }
            }
        }
        return any ? new CumulusShapes.Target(e.lod(), e.gridI0(), e.gridK0(), e.gridNi(), e.gridNk(), u, e.y0,
                cloud.x(), cloud.z(), cloud.radius()) : null;
    }

    @Override
    int[] compute(double x, double z) {
        int a = (int) Math.floor(x / cell) - i0, b = (int) Math.floor(z / cell) - k0;
        if (a < 0 || a >= ni || b < 0 || b >= nk) {
            return EMPTY;
        }
        int u = units[a * nk + b];
        if (u <= 0) {
            return EMPTY;
        }
        int bottom = CloudBase.layers(x - cx, z - cz, radius, layer);
        int thickness = Math.max(1, (int) Math.round(u * (double) CumulusShapes.UNIT / layer));
        return new int[] {bottom, bottom + thickness};
    }
}
