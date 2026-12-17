package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.RiverType.WaterClass;

final class RiverWaterClasses {
    private RiverWaterClasses() {}

    /** The five class biomes, in the order the design lists them. */
    static final java.util.List<PlanetBiomeSource.Named> BIOMES = java.util.List.of(
            PlanetBiomeSource.Named.MUDDY_RIVER, PlanetBiomeSource.Named.CLEAR_RIVER, PlanetBiomeSource.Named.BLACKWATER_RIVER,
            PlanetBiomeSource.Named.MELTWATER_RIVER, PlanetBiomeSource.Named.TUFA_RIVER);

    /** The five class biomes' registry keys: a spawn list that names vanilla's {@code river} names these too (they are rivers). */
    static final java.util.List<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>> KEYS = BIOMES.stream()
            .map(n -> net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME,
                    net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, n.field))).toList();

    /** A biome list with the class rivers added after it. */
    static java.util.List<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>> withClasses(
            java.util.List<net.minecraft.resources.ResourceKey<net.minecraft.world.level.biome.Biome>> list) {
        var all = new java.util.ArrayList<>(list);
        all.addAll(KEYS);
        return java.util.List.copyOf(all);
    }

    /** How many reach lookups the biome source has made: the test that river-free ground costs none and that a quart is looked up once. */
    static final java.util.concurrent.atomic.LongAdder LOOKUPS = new java.util.concurrent.atomic.LongAdder();

    /** What a quart's reach says about its water: the class, and whether the reach is GEOTHERMAL (never frozen). */
    record Reach(WaterClass water, boolean geothermal) {
        static final Reach NONE = new Reach(WaterClass.VANILLA, false);
    }

    /** The biome that carries a class, or null for the unchanged vanilla river water. */
    static PlanetBiomeSource.Named biomeOf(WaterClass water) {
        return switch (water) {
            case VANILLA -> null;
            case MUDDY -> PlanetBiomeSource.Named.MUDDY_RIVER;
            case CLEAR -> PlanetBiomeSource.Named.CLEAR_RIVER;
            case BLACK -> PlanetBiomeSource.Named.BLACKWATER_RIVER;
            case MILKY -> PlanetBiomeSource.Named.MELTWATER_RIVER;
            case TURQUOISE -> PlanetBiomeSource.Named.TUFA_RIVER;
        };
    }

    /**
     * Per reach: the one {@link Reach} all 17 of its stations share, or null when they differ (class or GEOTHERMAL). A river's class
     * changes rarely along a reach, so most quarts need no projection at all; built once per planet, from the finished station store.
     */
    private static final class Uniform {
        final Reach[] bySlot;

        Uniform(org.realisticworldgen.planet.RiverTypes store) {
            bySlot = new Reach[store.reachCount()];
            for (int slot = 0; slot < bySlot.length; slot++) {
                int cell = store.cell(slot);
                Reach first = null;
                boolean same = true;
                for (int k = 0; k < org.realisticworldgen.planet.RiverTypes.STATIONS && same; k++) {
                    RiverType type = store.station(slot, k);
                    if (type == null) {same = false; break;}
                    Reach r = new Reach(store.waterClass(cell, k / 16.0), type == RiverType.GEOTHERMAL);
                    if (first == null) first = r; else same = first.equals(r);
                }
                bySlot[slot] = same ? first : null;
            }
        }

        static Uniform of(PlanetModel p) {
            Uniform u = p.derived(Uniform.class);
            return u != null ? u : p.derive(Uniform.class, new Uniform(p.riverTypes()));
        }
    }

    /**
     * The class and the geothermal flag of the reach that owns the block column {@code (bx, bz)}, read from the owner slot the
     * sampler stored beside the column (no new scan) and one projection onto that reach. {@link Reach#NONE} where no reach owns it
     * (a rill included, which is a feature tag and not a reach) or the reach was not typed.
     */
    static Reach reachAt(PlanetModel p, int bx, int bz) {
        LOOKUPS.increment();
        long owner = p.channelOwner(bx, bz);
        if (owner == ChannelLayer.NO_OWNER || org.realisticworldgen.planet.riverform.RiverFeatures.isRill(owner)) return Reach.NONE;
        int cell = ChannelLayer.reachOf(owner);
        var store = p.riverTypes();
        int slot = store.slotOf(cell);
        if (slot < 0) return Reach.NONE;
        Reach whole = Uniform.of(p).bySlot[slot];
        if (whole != null) return whole;
        var face = p.grid.facePoint(bx, bz);
        double gx = (face.u() + 1) * p.grid.n * .5 - .5, gz = (face.v() + 1) * p.grid.n * .5 - .5;
        // the plain projection parameter: a quart needs the nearest station, not the lip offset a fall adds near its brink
        double t = org.realisticworldgen.planet.RiverNetwork.parameter(p.rivers.project(cell, gx, gz));
        RiverType type = store.at(cell, t);
        if (type == null) return Reach.NONE;
        return new Reach(store.waterClass(cell, t), type == RiverType.GEOTHERMAL);
    }
}
