package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.VolcanicGas;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.VolcanoWarnings;
import org.realisticworldgen.planet.Volcanoes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * VOLCANOES-V2 2.5, card VO-5b: the volcanoes of one level and the one place that says what state each is in. Every later
 * eruption lane (VO-10 plume, VO-11 bombs, VO-12 warning signs, VO-24 fronts, VO-25 ash) asks {@link World#view} and never the
 * clock directly, so an operator's {@code /volcano set} reaches all of them.
 *
 * <p>A {@link World} is built from plain data (a seed, the edifices, the phase point and the overrides) so the tests build one
 * without a server; {@link #of} binds it to a planet level and keeps it until the server stops.
 */
public final class VolcanoWorlds {
    private VolcanoWorlds() {}

    /** The summit of an edifice: block x, y, z. */
    public record Summit(int x, int y, int z) {}

    public static final class World {
        private final Map<Integer, Volcanoes.Edifice> byId = new ConcurrentHashMap<>();
        private final Map<Integer, VolcanoClock> clocks;
        private final List<Volcanoes.Edifice> edifices;
        private final VolcanoOverrides overrides;
        private final Function<Volcanoes.Edifice, Summit> summitOf;
        private final Map<Integer, Summit> summits = new ConcurrentHashMap<>();
        private final int wrapSide;

        /** A world on a plane that does not repeat (BOUNDED). */
        public World(long seed, List<Volcanoes.Edifice> edifices, double phaseX, double phaseZ, VolcanoOverrides overrides,
                     Function<Volcanoes.Edifice, Summit> summitOf) {
            this(seed, edifices, phaseX, phaseZ, overrides, summitOf, 0);
        }

        /** @param phaseX phase point for the spawn-phased edifice (the ACTIVE edifice nearest it restlesses on day 2 to 4)
         *  @param summitOf where an edifice's summit is (called once per edifice, lazily)
         *  @param wrapSide the planet side in blocks on a WRAPPED planet (every distance then uses the nearest repeat of an edifice),
         *         0 or less on a BOUNDED one. A CUBE planet is not supported here (see {@link VolcanoWorlds#of}). */
        public World(long seed, List<Volcanoes.Edifice> edifices, double phaseX, double phaseZ, VolcanoOverrides overrides,
                     Function<Volcanoes.Edifice, Summit> summitOf, int wrapSide) {
            this.wrapSide = Math.max(0, wrapSide);
            this.edifices = List.copyOf(edifices);
            this.overrides = overrides;
            this.summitOf = summitOf;
            for(var e : this.edifices) byId.put(e.id(), e);
            this.clocks = VolcanoClock.forWorld(seed, this.edifices, phaseX, phaseZ);
        }

        public List<Volcanoes.Edifice> edifices() {return edifices;}
        public VolcanoOverrides overrides() {return overrides;}
        public Volcanoes.Edifice edifice(int id) {return byId.get(id);}
        public VolcanoClock clock(int id) {return clocks.get(id);}

        /** The effective state of an edifice at a game tick: the operator's override, else the clock. */
        public VolcanoOverrides.View view(Volcanoes.Edifice e, long tick) {
            return overrides.effective(clocks.get(e.id()), tick);
        }

        public Summit summit(Volcanoes.Edifice e) {return summits.computeIfAbsent(e.id(), id -> summitOf.apply(e));}

        // ---------------------------------------------------------------- gas by state (VO-12)

        private record GasFactors(long tick, ConcurrentHashMap<Integer, Double> byId) {}
        private volatile GasFactors gasFactors = new GasFactors(Long.MIN_VALUE, new ConcurrentHashMap<>());

        /** What the gas of edifice {@code id} is multiplied by at {@code tick} ({@link VolcanoWarnings#gasMultiplier} of its
         *  effective state); 1 for an unknown id. Remembered for the tick it was asked at, so a path finder that asks for every
         *  node of a path reads one state per edifice per tick. */
        public double gasFactor(int id, long tick) {
            var f = gasFactors;
            if(f.tick() != tick) {
                f = new GasFactors(tick, new ConcurrentHashMap<>());
                gasFactors = f;
            }
            return f.byId().computeIfAbsent(id, k -> {
                var e = byId.get(k);
                return e == null ? 1.0 : VolcanoWarnings.gasMultiplier(view(e, tick).state());
            });
        }

        /** The factor for a chunk of gas: the largest of the factors of the edifices that own gas in it, 1 if it names none. */
        public double gasFactor(VolcanicGas.GasChunk chunk, long tick) {
            double best = 1;
            for(int id : chunk.owners()) best = Math.max(best, gasFactor(id, tick));
            return best;
        }

        /** The edifice whose centre is nearest (x, z), or null; with {@code activeOnly}, only one whose clock runs (ACTIVE). */
        public Volcanoes.Edifice nearest(double x, double z, boolean activeOnly) {
            Volcanoes.Edifice best = null;
            double bd = Double.MAX_VALUE;
            for(var e : edifices) {
                if(activeOnly && clocks.get(e.id()).activity() != VolcanoClock.Activity.ACTIVE) continue;
                double d = dist2(e, x, z);
                if(d < bd || d == bd && best != null && e.id() < best.id()) {bd = d; best = e;}
            }
            return best;
        }

        /** The nearest of {@code among} (centres) to (x, z), or null when it is empty. Ties go to the lower id. Used by
         *  {@code /volcano nearest gas} over the edifices whose craters hold gas. */
        public Volcanoes.Edifice nearestAmong(java.util.Collection<Volcanoes.Edifice> among, double x, double z) {
            Volcanoes.Edifice best = null;
            double bd = Double.MAX_VALUE;
            for(var e : among) {
                double d = dist2(e, x, z);
                if(d < bd || d == bd && best != null && e.id() < best.id()) {bd = d; best = e;}
            }
            return best;
        }

        private volatile java.util.function.DoubleBinaryOperator surface;
        /** Tells the world how to read the ground height at a block column (the steam cracks stand on it). */
        public World withSurface(java.util.function.DoubleBinaryOperator surface) {this.surface = surface; return this;}
        private volatile java.util.function.DoubleBinaryOperator water;
        /** Tells the world how to read the water surface at a block column (NaN where there is none): the crater lakes steam. */
        public World withWater(java.util.function.DoubleBinaryOperator water) {this.water = water; return this;}
        /** The water surface at (x, z), or NaN where the world was given none or the column holds none. */
        public double waterAt(Volcanoes.Edifice e, double x, double z) {
            var w = water;
            return w == null ? Double.NaN : w.applyAsDouble(x, z);
        }

        /** The ground height at (x, z) near edifice {@code e}; its summit's height when the world was given no surface. */
        public double surfaceAt(Volcanoes.Edifice e, double x, double z) {
            var s = surface;
            return s == null ? summit(e).y() : s.applyAsDouble(x, z);
        }

        /** Edifices whose centre is within {@code range} blocks of (x, z), nearest first, at most {@code cap}. */
        public List<Volcanoes.Edifice> within(double x, double z, double range, int cap) {
            double r2 = range * range;
            var out = new ArrayList<Volcanoes.Edifice>();
            for(var e : edifices) if(dist2(e, x, z) <= r2) out.add(e);
            out.sort(Comparator.<Volcanoes.Edifice>comparingDouble(e -> dist2(e, x, z)).thenComparingInt(Volcanoes.Edifice::id));
            return out.size() > cap ? new ArrayList<>(out.subList(0, cap)) : out;
        }

        /** The offset {@code target - from} along one axis; on a WRAPPED planet the shortest one (the planet repeats every side). */
        public double delta(double target, double from) {
            double d = target - from;
            return wrapSide > 0 ? d - wrapSide * Math.rint(d / wrapSide) : d;
        }

        /** The copy of the coordinate {@code target} (an edifice's x or z) that lies nearest {@code from} (the viewer's). */
        public double image(double target, double from) {return from + delta(target, from);}

        private double dist2(Volcanoes.Edifice e, double x, double z) {
            double dx = delta(e.x(), x), dz = delta(e.z(), z);
            return dx * dx + dz * dz;
        }
    }

    private static final Map<ServerLevel, World> WORLDS = new WeakHashMap<>();

    /** Drops every cached world when a server stops (each holds its level through the summit lookup). */
    public static void register() {
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
    }

    public static void forgetAll() {
        synchronized(WORLDS) {WORLDS.clear();}
    }

    /** The volcanoes of a planet level, or null for any other level and for a CUBE planet. A cube edifice carries a face and its
     *  x and z are per-face block coordinates, so a distance test across faces would name the wrong edifice; the cube is set aside,
     *  so it is refused here (the volcano commands and the state packet see no volcanoes) rather than answered wrongly. Server thread. */
    public static World of(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return null;
        if(generator.model().config.topology() == PlanetConfig.Topology.CUBE) return null;
        synchronized(WORLDS) {
            var cached = WORLDS.get(level);
            if(cached != null) return cached;
            var model = generator.model();
            var overrides = level.getDataStorage().computeIfAbsent(VolcanoOverrides.TYPE);
            if(!overrides.hasPhasePoint()) {
                var spawn = level.getRespawnData().pos();
                overrides.rememberPhasePoint(spawn.getX(), spawn.getZ());
            }
            var world = new World(model.seed, model.volcanoes.edifices(), overrides.phaseX(), overrides.phaseZ(), overrides, e -> {
                double[] c = model.volcanoes.craterCentre(e);
                int x = (int) Math.floor(c[0]), z = (int) Math.floor(c[1]);
                return new Summit(x, (int) Math.round(model.column(x, z).height()), z);
            }, model.config.topology() == PlanetConfig.Topology.WRAPPED ? model.config.side() : 0)
                    .withSurface((x, z) -> model.column((int) Math.floor(x), (int) Math.floor(z)).height())
                    .withWater((x, z) -> {
                        var c = model.column((int) Math.floor(x), (int) Math.floor(z));
                        return Double.isFinite(c.water()) && c.water() > c.height() ? c.water() : Double.NaN;
                    });
            WORLDS.put(level, world);
            return world;
        }
    }
}
