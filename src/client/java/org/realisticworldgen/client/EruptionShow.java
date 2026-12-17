package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;
import org.realisticworldgen.fabric.VolcanoStatesPayload.Entry;
import org.realisticworldgen.planet.EruptionBeat;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

/** VOLCANOES-V2 2.5 and 2.9, card VO-10: the numbers of the eruption sky show, PURE (no Minecraft types, no random source).
 *  A client draws an eruption from the {@code VolcanoStates} entry alone -- an id, a summit, a kind, a state, a style and the
 *  game tick the state began -- so everything here is a function of those and of the tick. Two clients holding the same
 *  states draw the same plume height, the same fountain and the same burst on the same tick; only the scatter of the
 *  particles inside them (which belongs to each client's own random source) differs.
 *
 *  <h2>What each state shows</h2>
 *  SLEEPING and RESTLESS show nothing here (the rumble, steam cracks and gas of RESTLESS are VO-12's). ERUPTING raises a
 *  plume and, by style, a fountain. COOLING lets the plume thin and sink over {@link #COOL_TAIL} ticks (the rock is still
 *  steaming), and a Hawaiian fountain die over {@link #FOUNTAIN_TAIL}.
 *
 *  <h2>Plume height by style (the card)</h2>
 *  Strombolian 60 to 150 blocks (a quiet height of 60 to 85 that each burst surges to 100 to 150 and that settles back over
 *  a few minutes); a Vulcanian blast 200 to 400, settling slower; a Plinian column to the ceiling (the build ceiling minus a
 *  margin, minus the vent's height: the mod has no cloud-deck height of its own, the cloud model's top is the build
 *  ceiling); Hawaiian, a fountain eruption, only a low fume of 30 to 50.
 *
 *  <h2>Cost</h2>
 *  At most {@link #MAX_SHOWN} edifices are drawn at once, the nearest, and the bids are capped; the Air budget thins the rest. */
public final class EruptionShow {
    private EruptionShow() {}

    /** Ticks for a plume to reach full strength after the eruption starts, to thin away after it ends, and for a Hawaiian fountain to die and to rise. */
    public static final long RAMP = 600, COOL_TAIL = 4800, FOUNTAIN_TAIL = 600, FOUNTAIN_RAMP = 300;
    /** The most erupting edifices drawn at once. */
    public static final int MAX_SHOWN = 3;
    /** Height ranges in blocks. */
    public static final double STROMBOLIAN_LOW = 60, STROMBOLIAN_HIGH = 150, VULCANIAN_LOW = 200, VULCANIAN_HIGH = 400,
            HAWAIIAN_LOW = 30, HAWAIIAN_HIGH = 50;
    /** The column of a Plinian eruption stands this high at least and at most, and the margin it keeps under the build ceiling. */
    public static final double PLINIAN_MIN = 300, PLINIAN_MAX = 560, CEILING_MARGIN = 40;
    /** How long a Strombolian burst's fountain stands, and a Vulcanian blast's. */
    public static final long BURST_LIFE = 60, BLAST_LIFE = 100;
    /** The surge a burst gives the plume settles back with these time constants (ticks). */
    public static final double BURST_TAU = 300, BLAST_TAU = 700;
    /** Fountain height ranges: Hawaiian curtains 10 to 40, Strombolian bursts 8 to 24, a Vulcanian blast 25 to 45. */
    public static final double CURTAIN_LOW = 10, CURTAIN_HIGH = 40, BURST_FOUNTAIN_LOW = 8, BURST_FOUNTAIN_HIGH = 24,
            BLAST_FOUNTAIN_LOW = 25, BLAST_FOUNTAIN_HIGH = 45;
    /** Gravity of a fountain's particles in blocks per tick squared (LavaSpatterParticle reads it). */
    public static final double LAUNCH_G = .02;
    /** The most particles a tick the column and the fountains may BID (the Air budget thins them further). */
    public static final double COLUMN_CAP = 30, FOUNTAIN_CAP = 24;

    /** What the plume of one edifice is now: how strong (0 to 1, particle density) and how tall (blocks above the summit). */
    public record Plume(double strength, double height) {
        public static final Plume NONE = new Plume(0, 0);
        public boolean none() {return !(strength > 0) || !(height > 0);}
    }

    /** What the fountain of one edifice is now: how strong (0 to 1), how tall in blocks, and the length of the fissure it
     *  stands along (0 for a point vent). */
    public record Fountain(double strength, double height, double length) {
        public static final Fountain NONE = new Fountain(0, 0, 0);
        public boolean none() {return !(strength > 0) || !(height > 0);}
    }

    private static double smooth(double t) {
        double c = Math.clamp(t, 0, 1);
        return c * c * (3 - 2 * c);
    }

    private static double unit(int id, long salt) {
        return Noise.unit(Noise.mix(0x4552555054494F4EL + 0x9E3779B97F4A7C15L * (id + 1L)) ^ (salt * 0xC2B2AE3D27D4EB4FL));
    }

    /** The plume of an edifice at a game tick. */
    public static Plume plume(Entry e, long now) {
        long in = Math.max(0, e.ticksIn(now));
        if(e.state() == State.ERUPTING) {
            double s = smooth(in / (double)RAMP);
            double h = height(e, in, now);
            if(!(h > 0)) return Plume.NONE;
            return new Plume(s, h * (.35 + .65 * s));
        }
        if(e.state() == State.COOLING) {
            double s = 1 - smooth(in / (double)COOL_TAIL);
            if(!(s > 0)) return Plume.NONE;
            double h = quietHeight(e);
            if(!(h > 0)) return Plume.NONE;
            return new Plume(s, h * (.3 + .7 * s));
        }
        return Plume.NONE;
    }

    /** The height a style settles at between bursts. */
    private static double quietHeight(Entry e) {
        return switch(e.style()) {
            case HAWAIIAN -> HAWAIIAN_LOW + (HAWAIIAN_HIGH - HAWAIIAN_LOW) * unit(e.id(), 1);
            case STROMBOLIAN -> STROMBOLIAN_LOW + 25 * unit(e.id(), 2);
            case PLINIAN -> Math.max(80, plinianCeiling(e) * .6);
            case NONE -> 0;
        };
    }

    private static double plinianCeiling(Entry e) {
        return Math.clamp(CloudGeometry.TOP_Y - CEILING_MARGIN - e.y(), PLINIAN_MIN, PLINIAN_MAX);
    }

    private static double height(Entry e, long in, long now) {
        double quiet = quietHeight(e);
        switch(e.style()) {
            case PLINIAN: {
                // The column climbs for three game minutes and then stands at the ceiling.
                double top = plinianCeiling(e);
                return quiet + (top - quiet) * smooth(in / (double)(3 * 1200L));
            }
            case STROMBOLIAN: {
                var burst = EruptionBeat.latestAtOrBefore(e.id(), e.stateStart(), now);
                if(burst == null) return quiet;
                double v = unit(e.id(), 1000L + burst.index());
                double peak = burst.vulcanian() ? VULCANIAN_LOW + (VULCANIAN_HIGH - VULCANIAN_LOW) * v
                        : 100 + (STROMBOLIAN_HIGH - 100) * v;
                double tau = burst.vulcanian() ? BLAST_TAU : BURST_TAU;
                return quiet + Math.max(0, peak - quiet) * Math.exp(-(now - burst.tick()) / tau);
            }
            default:
                return quiet;
        }
    }

    /** The fountain of an edifice at a game tick. */
    public static Fountain fountain(Entry e, long now) {
        long in = Math.max(0, e.ticksIn(now));
        switch(e.style()) {
            case HAWAIIAN: {
                double s;
                if(e.state() == State.ERUPTING) s = smooth(in / (double)FOUNTAIN_RAMP);
                else if(e.state() == State.COOLING) s = 1 - smooth(in / (double)FOUNTAIN_TAIL);
                else return Fountain.NONE;
                if(!(s > 0)) return Fountain.NONE;
                // A curtain pulses: its peak is the volcano's own, and it breathes between about three quarters and full over about 140 ticks.
                double peak = CURTAIN_LOW / .75 + (CURTAIN_HIGH - CURTAIN_LOW / .75) * unit(e.id(), 3);
                double phase = unit(e.id(), 4) * Math.PI * 2;
                double h = peak * (.875 + .125 * Math.sin(now * 2 * Math.PI / 140.0 + phase));
                return new Fountain(s, Math.max(CURTAIN_LOW * s, h * (.4 + .6 * s)), Math.clamp(12 + e.radius() * .12, 12, 48));
            }
            case STROMBOLIAN: {
                if(e.state() != State.ERUPTING) return Fountain.NONE;
                var burst = EruptionBeat.latestAtOrBefore(e.id(), e.stateStart(), now);
                if(burst == null) return Fountain.NONE;
                long life = burst.vulcanian() ? BLAST_LIFE : BURST_LIFE;
                long since = now - burst.tick();
                if(since >= life) return Fountain.NONE;
                double v = unit(e.id(), 2000L + burst.index());
                double h = burst.vulcanian() ? BLAST_FOUNTAIN_LOW + (BLAST_FOUNTAIN_HIGH - BLAST_FOUNTAIN_LOW) * v
                        : BURST_FOUNTAIN_LOW + (BURST_FOUNTAIN_HIGH - BURST_FOUNTAIN_LOW) * v;
                // Up in a few ticks, then dying away.
                double s = Math.min(1, (since + 1) / 5.0) * Math.pow(1 - since / (double)life, 1.5);
                return new Fountain(s, h, 0);
            }
            default:
                return Fountain.NONE;
        }
    }

    /** The unit vector a fissure runs along (a hashed direction for the edifice; a point vent has length 0 anyway). */
    public static double[] fissure(Entry e) {
        double a = unit(e.id(), 5) * Math.PI * 2;
        return new double[]{Math.cos(a), Math.sin(a)};
    }

    /** The initial vertical speed, in blocks a tick, that carries a particle {@code height} blocks up under {@link #LAUNCH_G}. */
    public static double launchSpeed(double height) {
        return Math.sqrt(2 * LAUNCH_G * Math.max(0, height));
    }

    /** The chance in one tick of a silent flash inside the plume: a Plinian column is electric, a Vulcanian surge less so,
     *  an ordinary Strombolian plume and a Hawaiian fume not at all. */
    public static double boltChance(Entry e, Plume p) {
        if(p.none()) return 0;
        return switch(e.style()) {
            case PLINIAN -> .025 * p.strength();
            case STROMBOLIAN -> .02 * Math.clamp((p.height() - 100) / 200.0, 0, 1) * p.strength();
            default -> 0;
        };
    }

    /** The band of the column, in blocks above the summit, that flashes live in: the body of the cloud, never the throat. */
    public static double[] boltBand(double height) {
        return new double[]{height * .38, height * .92};
    }

    /** How much of the plume's base is lit from below by the lava: 0 by day, up to 1 at full night at full strength. */
    public static double underlight(double night, double strength) {
        return Math.clamp(night, 0, 1) * Math.clamp(strength, 0, 1);
    }

    /** How far from the summit a plume or fountain of this height is worth drawing. */
    public static double seeRange(double height) {
        return Math.clamp(190 + 3 * height, 190, 1500);
    }

    /** Billows a tick the column of one edifice asks for at {@code distance} blocks: more for a taller column (its volume), fading
     *  with distance over the see range, and never more than {@link #COLUMN_CAP}. */
    public static double columnRate(Plume p, double distance) {
        if(p.none()) return 0;
        double size = Math.min(2.5, Math.sqrt(p.height() / 54.0));
        return Math.min(COLUMN_CAP, 9 * size * p.strength() * AirBudget.fade(distance, 60, seeRange(p.height())));
    }

    /** Clots a tick the fountain of one edifice asks for at {@code distance} blocks, never more than {@link #FOUNTAIN_CAP}. */
    public static double fountainRate(Fountain f, double distance) {
        if(f.none()) return 0;
        double body = .6 + .4 * Math.clamp(f.height() / CURTAIN_HIGH, 0, 1);
        double wide = f.length() > 0 ? 1 + Math.min(1, f.length() / 48.0) : 1;
        return Math.min(FOUNTAIN_CAP, 6 * body * wide * f.strength() * AirBudget.fade(distance, 80, seeRange(f.height() * 4)));
    }

    /** The edifices worth drawing now: those showing a plume or a fountain, within {@link #seeRange} of (x, z), the nearest
     *  {@link #MAX_SHOWN} of them. */
    public static List<Entry> shown(List<Entry> entries, double x, double z, long now) {
        var out = new ArrayList<Entry>();
        var dist = new ArrayList<Double>();
        for(var e : entries) {
            if(e.state() != State.ERUPTING && e.state() != State.COOLING) continue;
            var p = plume(e, now);
            var f = fountain(e, now);
            if(p.none() && f.none()) continue;
            double dx = e.x() + .5 - x, dz = e.z() + .5 - z, d = Math.sqrt(dx * dx + dz * dz);
            if(d > seeRange(Math.max(p.height(), f.height() * 4))) continue;
            int at = out.size();
            while(at > 0 && dist.get(at - 1) > d) at--;
            out.add(at, e);
            dist.add(at, d);
            if(out.size() > MAX_SHOWN) {out.remove(MAX_SHOWN); dist.remove(MAX_SHOWN);}
        }
        return out;
    }
}
