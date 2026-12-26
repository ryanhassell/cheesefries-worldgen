package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.VolcanoWarnings;
import org.realisticworldgen.planet.VolcanoWarnings.Stream;
import org.realisticworldgen.planet.Volcanoes;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * VOLCANOES-V2 2.5, card VO-12: the warning signs of a volcano that is about to erupt, played on the server. Everything is
 * visual, audible or behavioural: <b>no block is ever written</b> (so the eruption write policy, 2.6, has nothing to gate here).
 *
 * <p>Once a second per planet level, for each volcano within reach of a player, in the state {@link VolcanoWorlds.World#view}
 * names (so an operator's {@code /volcano set} reaches every sign):
 * <ul>
 * <li><b>RESTLESS</b>: a rumble sound at the summit on the rumble stream (every 1 to 3 game minutes); a small quake, as a
 *     {@link VolcanoQuakePayload.Quake} to each player within 300 blocks, on the quake stream (every 2 to 6 minutes); 2 to 5
 *     cracks on the upper cone that begin to steam one after another through the phase; steam over the crater lake.</li>
 * <li><b>Animals</b> within 250 blocks of a volcano that WILL erupt walk away from it during the last game day before it does
 *     and while it does ({@link VolcanoWarnings#flees}); one restless spell in three fizzles and its animals stay.</li>
 * <li><b>Gas</b>: every gas the volcano owns is multiplied by its state ({@link #gasFactor}); the players', mobs', path finding
 *     and spawning readings all go through it.</li>
 * </ul>
 * The streams are hashed from the edifice and the start of its phase, never from the tick of the sweep, so they are the same
 * however late the server looks ({@link VolcanoWarnings}).
 */
public final class VolcanoUnrest {
    private VolcanoUnrest() {}

    /** Ticks between sweeps of a level, and between two arming rounds of the animals. */
    public static final int PERIOD = 20, FLEE_PERIOD = 40;
    /** Blocks from a player within which a volcano is looked at at all (the furthest sign is the rumble). */
    public static final double REACH = VolcanoWarnings.RUMBLE_RANGE + 16;
    /** Blocks from a player past which a volcano is not looked at (its animals can still be loaded up to the simulation distance). */
    static final double FAR = 800;
    /** Blocks from a player within which a crack or the crater lake is given its steam. */
    public static final double STEAM_REACH = 96;
    /** The goal priority of the animals' flight: under panic (1) and over grazing and wandering. */
    public static final int FLEE_PRIORITY = 2;
    /** Most animals armed per volcano per round. */
    public static final int MAX_ANIMALS = 160;

    /** What a volcano is doing at a tick, as the signs read it. {@code start} and {@code end} bound the current state (an
     *  operator's override counts: its {@code from} and {@code until}); {@code willErupt} says whether a RESTLESS spell ends in
     *  an eruption (an operator's restless always does, so a staged show has its animals). A volcano that never cycles reads
     *  SLEEPING from 0 to {@link Long#MAX_VALUE}. */
    public record Read(State state, long start, long end, boolean willErupt) {
        public long ticksIn(long tick) {return tick - start;}
        public long ticksToEnd(long tick) {return end == Long.MAX_VALUE ? Long.MAX_VALUE : end - tick;}
        public boolean flees(long tick) {return VolcanoWarnings.flees(state, willErupt, ticksToEnd(tick));}
    }

    public static Read read(VolcanoWorlds.World world, Volcanoes.Edifice e, long tick) {
        var view = world.view(e, tick);
        if(view.overridden()) {
            var o = world.overrides().active(e.id(), tick);
            return new Read(view.state(), view.start(), o == null ? Long.MAX_VALUE : o.until(), view.state() == State.RESTLESS || view.state() == State.ERUPTING);
        }
        if(!view.timed()) return new Read(State.SLEEPING, 0, Long.MAX_VALUE, false);
        var clock = world.clock(e.id());
        var phase = clock.phase(tick);
        boolean will = phase.state() == State.RESTLESS ? !clock.cycle(phase.cycle()).fizzled() : phase.state() == State.ERUPTING;
        return new Read(phase.state(), phase.start(), phase.end(), will);
    }

    /** The signs a volcano gives in the ticks {@code (after, now]}: the rumbles and the quakes that fall in it, and how many of
     *  its cracks steam at {@code now}. Empty unless RESTLESS, whatever the clock says elsewhere. Pure. */
    public record Signs(List<Long> rumbles, List<Long> quakes, int steaming) {
        public static final Signs NONE = new Signs(List.of(), List.of(), 0);
        public boolean any() {return !rumbles.isEmpty() || !quakes.isEmpty() || steaming > 0;}
    }

    public static Signs signs(Read r, int id, double radius, double crater, long after, long now) {
        return signs(r, id, radius, crater, after, now, Pressure.FULL);
    }

    /** The chamber under a volcano as the signs read it (VC-5): its overpressure at a tick, and the highest it reaches in the
     *  current restless phase. {@link #FULL} is a chamber at full strength (an operator's staged show, or a world with no chamber
     *  to read), which scales nothing. */
    public record Pressure(java.util.function.DoubleUnaryOperator at, double peak) {
        public static final Pressure FULL = new Pressure(t -> 1, 1);
    }

    /** The chamber of {@code e} at {@code tick}: an operator's override shows the full signs (the clock's chamber has nothing to
     *  do with a staged state); else the clock's own overpressure, with the phase's peak read at the end of a restless phase. */
    public static Pressure pressure(VolcanoWorlds.World world, Volcanoes.Edifice e, long tick) {
        if(world.view(e, tick).overridden()) return Pressure.FULL;
        var clock = world.clock(e.id());
        if(clock == null || !clock.reservoir().molten()) return Pressure.FULL;
        var phase = clock.phase(tick);
        double peak = phase.state() == State.RESTLESS ? clock.overpressure(phase.end()) : 1;
        return new Pressure(t -> clock.overpressure((long) t), peak);
    }

    /** The signs with the chamber's pressure in them: the rumbles thinned by it, the cracks opening as it climbs. The quakes are
     *  all listed (their strength is scaled where they are shaken, {@link VolcanoWarnings#quakeStrength(double, double)}). */
    public static Signs signs(Read r, int id, double radius, double crater, long after, long now, Pressure p) {
        if(r.state() != State.RESTLESS) return Signs.NONE;
        long length = r.end() == Long.MAX_VALUE ? VolcanoWarnings.CRACK_BY : r.end() - r.start();
        var cracks = VolcanoWarnings.cracks(id, r.start(), length, radius, crater);
        return new Signs(VolcanoWarnings.eventsIn(id, r.start(), r.end(), Stream.RUMBLE, after, now, p.at()),
                VolcanoWarnings.eventsIn(id, r.start(), r.end(), Stream.QUAKE, after, now),
                p == Pressure.FULL ? VolcanoWarnings.steaming(cracks, r.ticksIn(now))
                        : VolcanoWarnings.steamingByPressure(cracks, r.ticksIn(now), p.at().applyAsDouble(now), p.peak()));
    }

    // ---------------------------------------------------------------- gas by state

    /** The factor the gas of a chunk is multiplied by at {@code level}'s clock; 1 off a planet and for a chunk of no volcano. */
    public static double gasFactor(net.minecraft.world.level.Level level, org.realisticworldgen.planet.VolcanicGas.GasChunk chunk) {
        if(chunk.owners().length == 0 || !(level instanceof ServerLevel server)) return 1;
        var world = VolcanoWorlds.of(server);
        return world == null ? 1 : world.gasFactor(chunk, server.getGameTime());
    }

    /** {@link #scaled} for a world and a tick in hand (what the server's reading does, and what a test can run). */
    public static double scaledBy(VolcanoWorlds.World world, org.realisticworldgen.planet.VolcanicGas.GasChunk chunk, long tick, double c) {
        if(c <= 0) return c;
        return Math.min(1, c * world.gasFactor(chunk, tick));
    }

    /** A raw concentration scaled by the state of the volcano that owns the chunk's gas, capped at 1. Zero stays zero. */
    public static double scaled(net.minecraft.world.level.Level level, org.realisticworldgen.planet.VolcanicGas.GasChunk chunk, double c) {
        if(c <= 0) return c;
        return Math.min(1, c * gasFactor(level, chunk));
    }

    /** The concentration at a point of a planet level, state scaled: what breathing, path finding and spawning read. */
    public static double concentration(net.minecraft.world.level.Level level, org.realisticworldgen.planet.VolcanicGas gas, int x, double y, int z) {
        var chunk = gas.chunk(Math.floorDiv(x, 16), Math.floorDiv(z, 16));
        return scaled(level, chunk, org.realisticworldgen.planet.VolcanicGas.concentration(chunk, x, y, z));
    }

    // ---------------------------------------------------------------- registration

    private static final Map<ServerLevel, Long> LAST = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<Long, List<CrackPoint>>> CRACKS = new WeakHashMap<>();

    public static void register() {
        VolcanoQuakePayload.register();
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            long now = level.getGameTime();
            if(now % PERIOD == 11 && !level.players().isEmpty()) {
                long after;
                synchronized(LAST) {
                    Long last = LAST.put(level, now);
                    after = last == null ? now - PERIOD : Math.max(last, now - 4L * PERIOD);
                }
                sweep(level, after, now);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            synchronized(LAST) {LAST.clear(); CRACKS.clear();}
        });
    }

    // ---------------------------------------------------------------- the sweep

    /** A crack, placed on the ground. */
    record CrackPoint(double x, double y, double z, long after, int rank) {}

    // Same stable order as VolcanoWarnings.steamingByPressure. Assign the rank
    // once for at most five cracks, keeping particle and random draws in source order.
    static int openingRank(List<VolcanoWarnings.Crack> cracks, int index) {
        long after = cracks.get(index).appearsAfter();
        int rank = 0;
        for(int i = 0; i < cracks.size(); i++) {
            long other = cracks.get(i).appearsAfter();
            if(other < after || other == after && i < index) rank++;
        }
        return rank;
    }

    /** The volcano's signs for the ticks in {@code (after, now]}. Runs on the server thread. */
    static void sweep(ServerLevel level, long after, long now) {
        var world = VolcanoWorlds.of(level);
        if(world == null || world.edifices().isEmpty()) return;
        var players = level.players();
        boolean flee = now % FLEE_PERIOD < PERIOD;
        for(var e : world.edifices()) {
            if(world.clock(e.id()).activity() != VolcanoClock.Activity.ACTIVE && world.overrides().active(e.id(), now) == null) continue;
            var summit = world.summit(e);
            double near = Double.MAX_VALUE;
            for(var p : players) {
                double dx = world.delta(summit.x(), p.getX()), dz = world.delta(summit.z(), p.getZ());
                near = Math.min(near, Math.hypot(dx, dz));
            }
            if(near > FAR) continue;
            var r = read(world, e, now);
            if(r.state() == State.RESTLESS && near <= REACH) restless(level, world, e, summit, r, after, now, near);
            if(now > after && r.state() == State.ERUPTING && near <= RIM_REACH + 1) warnRim(level, world, e, summit, now);
            if(flee && r.flees(now)) moveAnimalsAway(level, world, summit, now);
        }
    }

    // A client fountain runs on a separate beat. Only the server knows the actual bomb ticks.
    private static final int RIM_REACH = 72, LEAD = 70; // The soft rumble lasts about 67 ticks at .85 pitch.

    /** Disjoint one-second windows. Never look through a phase boundary or the end of an override. */
    static long rimVolley(VolcanoWorlds.World world, Volcanoes.Edifice e, long now) {
        var clock = world.clock(e.id());
        if(clock.activity() != VolcanoClock.Activity.ACTIVE) return -1;
        var view = world.view(e, now);
        if(view.state() != State.ERUPTING || view.style() != VolcanoClock.Style.STROMBOLIAN) return -1;
        long first = now + LEAD, limit = first + PERIOD;
        if(!view.overridden()) {
            var burst = clock.burstAtOrAfter(first);
            if(burst == null || burst.tick() >= limit) return -1;
            var then = world.view(e, burst.tick());
            return !then.overridden() && then.start() == view.start() ? burst.tick() : -1;
        }
        for(long t = first; t < limit; t++) {
            var then = world.view(e, t);
            if(!then.overridden() || then.start() != view.start()) break;
            if(VolcanicBombs.shotAt(clock, then, t) != null) return t;
        }
        return -1;
    }

    static float rimVolume(double dx, double dy, double dz) {
        if(dy < -4) return 0;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return .18f * (float) Math.clamp((RIM_REACH - d) / 24, 0, 1);
    }

    private static void warnRim(ServerLevel level, VolcanoWorlds.World world, Volcanoes.Edifice e,
                                VolcanoWorlds.Summit summit, long now) {
        long volley = rimVolley(world, e, now);
        if(volley < 0 || VolcanicBombs.live(level) >= VolcanicBombs.MAX_LIVE
                || !level.hasChunk(Math.floorDiv(summit.x(), 16), Math.floorDiv(summit.z(), 16))) return;
        for(var p : level.players()) {
            if(p.isSpectator() || !p.onGround()) continue;
            // Use the physical launch position, even on a wrapped map. Each listener hears only their own ground.
            float gain = rimVolume(p.getX() - summit.x() - .5, p.getY() - summit.y(), p.getZ() - summit.z() - .5);
            if(!(gain > 0) || !level.canSeeSky(p.blockPosition().above())) continue;
            // Full skylight also reaches under glass. A bomb still strikes the roof.
            int x = p.getBlockX(), z = p.getBlockZ();
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if(chunk == null || Heights.top(chunk, Heightmap.Types.MOTION_BLOCKING, x, z) > p.getBlockY()) continue;
            p.connection.send(new ClientboundSoundPacket(AtmosphereContent.sound("volcano.rumble"),
                    SoundSource.AMBIENT, p.getX(), p.getY(), p.getZ(), gain, .85f, volley ^ e.id()));
        }
    }

    private static void restless(ServerLevel level, VolcanoWorlds.World world, Volcanoes.Edifice e, VolcanoWorlds.Summit summit,
                                 Read r, long after, long now, double nearest) {
        var pressure = pressure(world, e, now);
        var signs = signs(r, e.id(), e.radius(), e.crater(), after, now, pressure);
        // The rumble: once per event, heard by whoever is in range of the sound.
        for(long t : signs.rumbles()) {
            double pitch = .45 + .2 * hash(e.id(), t);
            level.playSound(null, summit.x() + .5, summit.y(), summit.z() + .5, AtmosphereContent.sound("volcano.rumble").value(),
                    SoundSource.AMBIENT, (float) (VolcanoWarnings.RUMBLE_RANGE / 16), (float) pitch);
        }
        // The quakes: a shake, sized by each player's distance.
        for(long t : signs.quakes()) {
            for(var p : level.players()) {
                double d = Math.hypot(world.delta(summit.x(), p.getX()), world.delta(summit.z(), p.getZ()));
                double strength = VolcanoWarnings.quakeStrength(d, pressure.at().applyAsDouble(t));
                if(strength <= 0 || !ServerPlayNetworking.canSend(p, VolcanoQuakePayload.Quake.TYPE)) continue;
                int ticks = (int) Math.round(VolcanoQuakePayload.MIN_TICKS + 50 * (.4 + .6 * hash(e.id(), t + 1)));
                ServerPlayNetworking.send(p, new VolcanoQuakePayload.Quake(ticks, (float) strength));
            }
        }
        // The steam: only where a player is near enough to see it.
        if(nearestToPoints(level, world, e, summit) > STEAM_REACH + e.radius()) return;
        var cracks = signs.steaming() == 0 ? List.<CrackPoint>of() : cracksOf(level, world, e, summit, r);
        long ticksIn = r.ticksIn(now);
        for(var c : cracks) {
            if(c.rank() >= signs.steaming() || ticksIn < c.after() || !playerWithin(level, world, c.x(), c.z(), STEAM_REACH)) continue;
            // A puff of white steam, rising; stronger a little as the phase goes on.
            int puffs = 1 + (ticksIn > c.after() + 2 * VolcanoWarnings.MINUTE ? 1 : 0);
            for(int i = 0; i < puffs; i++)
                level.sendParticles(ParticleTypes.CLOUD, c.x() + (level.getRandom().nextDouble() - .5) * .6, c.y(),
                        c.z() + (level.getRandom().nextDouble() - .5) * .6, 0, 0, 1, 0, .05 + .03 * level.getRandom().nextDouble());
        }
        if(e.lake() && playerWithin(level, world, summit.x(), summit.z(), STEAM_REACH)) {
            double water = world.waterAt(e, summit.x(), summit.z());
            if(Double.isFinite(water)) {
                double spread = Math.max(3, e.crater() * .5);
                for(int i = 0; i < 3; i++)
                    level.sendParticles(ParticleTypes.CLOUD, summit.x() + .5 + (level.getRandom().nextDouble() - .5) * 2 * spread, water + .3,
                            summit.z() + .5 + (level.getRandom().nextDouble() - .5) * 2 * spread, 0, 0, 1, 0, .04 + .03 * level.getRandom().nextDouble());
            }
        }
    }

    private static double hash(int id, long t) {
        return org.realisticworldgen.planet.Noise.unit(org.realisticworldgen.planet.Noise.mix(0x564F4C52554DL ^ (id * 0x9E3779B97F4A7C15L)) + t * 0xC2B2AE3D27D4EB4FL);
    }

    private static double nearestToPoints(ServerLevel level, VolcanoWorlds.World world, Volcanoes.Edifice e, VolcanoWorlds.Summit summit) {
        double best = Double.MAX_VALUE;
        for(var p : level.players())
            best = Math.min(best, Math.hypot(world.delta(summit.x(), p.getX()), world.delta(summit.z(), p.getZ())));
        return best;
    }

    private static boolean playerWithin(ServerLevel level, VolcanoWorlds.World world, double x, double z, double range) {
        for(var p : level.players()) if(Math.hypot(world.delta(x, p.getX()), world.delta(z, p.getZ())) <= range) return true;
        return false;
    }

    /** The cracks of the current restless phase, placed on the ground, remembered so the ground is read once. */
    private static List<CrackPoint> cracksOf(ServerLevel level, VolcanoWorlds.World world, Volcanoes.Edifice e, VolcanoWorlds.Summit summit, Read r) {
        synchronized(LAST) {
            var perLevel = CRACKS.computeIfAbsent(level, l -> new HashMap<>());
            if(perLevel.size() > 256) perLevel.clear();
            long key = ((long) e.id() << 40) ^ r.start();
            return perLevel.computeIfAbsent(key, k -> {
                long length = r.end() == Long.MAX_VALUE ? VolcanoWarnings.CRACK_BY : r.end() - r.start();
                var out = new ArrayList<CrackPoint>();
                var cracks = VolcanoWarnings.cracks(e.id(), r.start(), length, e.radius(), e.crater());
                for(int i = 0; i < cracks.size(); i++) {
                    var c = cracks.get(i);
                    double x = summit.x() + .5 + Math.cos(c.angle()) * c.distance(), z = summit.z() + .5 + Math.sin(c.angle()) * c.distance();
                    out.add(new CrackPoint(x, world.surfaceAt(e, x, z) + 1, z, c.appearsAfter(), openingRank(cracks, i)));
                }
                return List.copyOf(out);
            });
        }
    }

    // ---------------------------------------------------------------- the animals

    /** Animals worth moving: grazing and wild creatures that walk, not pets, not led, not ridden. */
    public static boolean fleeable(PathfinderMob mob) {
        return mob.isAlive() && mob.getType().getCategory() == MobCategory.CREATURE
                && !(mob instanceof TamableAnimal t && t.isTame())
                && !(mob instanceof Leashable l && l.isLeashed())
                && !mob.isPassenger() && !mob.isVehicle() && mob.getTarget() == null;
    }

    /** Arms the flight of every animal of {@code mobs} within {@link VolcanoWarnings#FLEE_RANGE} blocks of the summit
     *  and puts the goal into the ones that have none. Returns how many were armed. */
    public static int armAnimals(Collection<? extends PathfinderMob> mobs, VolcanoWorlds.World world, VolcanoWorlds.Summit summit, long now) {
        int armed = 0;
        for(var mob : mobs) {
            if(armed >= MAX_ANIMALS) break;
            double dx = world.delta(mob.getX(), summit.x() + .5), dz = world.delta(mob.getZ(), summit.z() + .5);
            if(!VolcanoWarnings.inFleeRange(Math.hypot(dx, dz)) || !fleeable(mob)) continue;
            flight(mob).arm(mob.getX() - dx, mob.getZ() - dz, now + FLEE_PERIOD * 2L);
            armed++;
        }
        return armed;
    }

    static void moveAnimalsAway(ServerLevel level, VolcanoWorlds.World world, VolcanoWorlds.Summit summit, long now) {
        double r = VolcanoWarnings.FLEE_RANGE;
        var box = new AABB(summit.x() - r, level.getMinY(), summit.z() - r, summit.x() + r, level.getMaxY(), summit.z() + r);
        armAnimals(level.getEntitiesOfClass(PathfinderMob.class, box, VolcanoUnrest::fleeable), world, summit, now);
    }

    /** The flight goal of a mob, added on first use. */
    public static Flight flight(PathfinderMob mob) {
        for(var wrapped : mob.getGoalSelector().getAvailableGoals())
            if(wrapped.getGoal() instanceof Flight f) return f;
        var f = new Flight(mob);
        mob.getGoalSelector().addGoal(FLEE_PRIORITY, f);
        return f;
    }

    /** Whether a mob has the flight goal, armed or not. */
    public static boolean hasFlight(PathfinderMob mob) {
        for(var wrapped : mob.getGoalSelector().getAvailableGoals()) if(wrapped.getGoal() instanceof Flight) return true;
        return false;
    }

    /** The point {@code hop} blocks from (mx, mz) directly away from (fx, fz), turned by {@code turn} radians. A mob standing on
     *  the point itself is sent east. Pure. */
    public static double[] stepAway(double mx, double mz, double fx, double fz, double hop, double turn) {
        double dx = mx - fx, dz = mz - fz, len = Math.hypot(dx, dz);
        if(len < 1e-6) {dx = 1; dz = 0; len = 1;}
        double a = Math.atan2(dz, dx) + turn;
        return new double[]{mx + Math.cos(a) * hop, mz + Math.sin(a) * hop};
    }

    /** Walking away from the volcano, a hop of 24 blocks at a time, for as long as a sweep keeps arming it (it stops being armed
     *  once the animal is past 250 blocks). */
    public static final class Flight extends Goal {
        private static final double HOP = 24, SPEED = 1.15;
        private static final double[] TURNS = {0, .7, -.7, 1.4, -1.4};
        private final PathfinderMob mob;
        private double fromX, fromZ;
        private long until = Long.MIN_VALUE;

        Flight(PathfinderMob mob) {
            this.mob = mob;
            setFlags(EnumSet.of(Flag.MOVE));
        }

        /** Flee from (fromX, fromZ), the volcano as the mob's own copy of the planet sees it, until game tick {@code until}. */
        public void arm(double fromX, double fromZ, long until) {
            this.fromX = fromX;
            this.fromZ = fromZ;
            this.until = until;
        }

        public boolean armed() {return mob.level().getGameTime() < until;}

        @Override public boolean canUse() {return armed();}
        @Override public boolean canContinueToUse() {return armed() && !mob.getNavigation().isDone();}
        @Override public void stop() {mob.getNavigation().stop();}

        @Override public void start() {
            var level = mob.level();
            for(double turn : TURNS) {
                double[] to = stepAway(mob.getX(), mob.getZ(), fromX, fromZ, HOP, turn);
                int x = (int) Math.floor(to[0]), z = (int) Math.floor(to[1]);
                if(!level.hasChunk(Math.floorDiv(x, 16), Math.floorDiv(z, 16))) continue;
                int y = Heights.free(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                if(mob.getNavigation().moveTo(to[0], y, to[1], SPEED)) return;
            }
        }
    }
}
