package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Fumaroles;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Volcanoes;

/** SB-MP1. A refinement of an existing VOLCANO claim, after cave and obsidian flow priority. */
final class Malpais {
    private Malpais() {}

    static boolean claims(PlanetModel m, int x, int z, PlanetModel.Sample s) {
        if (!Fumaroles.dryGround(m.config.seaLevel(), s.height(), s.water())) return false;
        var v = m.volcanoes;
        var place = v.place(x, z);
        if (place == null || !plain(place.part(), place.edifice().kind(), place.t(), place.edifice().silica()))
            return false;
        // Match the actual cover pass. A lobe kipuka has no volcanic ground. A
        // hill emerging through a field's sheet is a separate model veto.
        if (!youngBasalt(v.ground(x, z)) || m.kipuka(x, z)) return false;
        // Same four samples and rise/run measure as the generator's surface pass.
        return gentle(m.column(x + 4, z).height() - m.column(x - 4, z).height(),
                m.column(x, z + 4).height() - m.column(x, z - 4).height());
    }

    static boolean youngBasalt(Volcanoes.Ground g) {
        return g != null && g.flowUnit() && g.age() < Volcanoes.SOIL_AGE
                && (g.top() == Volcanoes.Cover.AA || g.top() == Volcanoes.Cover.PAHOEHOE);
    }

    static boolean plain(Volcanoes.Part part, Volcanoes.Kind kind, double t, double silica) {
        // In Shape.place, t = 1 is the foot of the flank. Only mapped lava
        // tongues extending out onto that skirt qualify, never the apron itself.
        return silica < .45 && (part == Volcanoes.Part.FIELD && kind == Volcanoes.Kind.FIELD
                || part == Volcanoes.Part.LOBE && kind == Volcanoes.Kind.SHIELD && t >= 1);
    }

    static boolean gentle(double eastWest, double southNorth) {
        return Math.max(Math.abs(eastWest), Math.abs(southNorth)) / 8 < .12;
    }
}
