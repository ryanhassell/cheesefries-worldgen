package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.EruptionWrites.Channel;
import org.realisticworldgen.fabric.EruptionWrites.Verdict;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.VolcanoClock.Style;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;

/**
 * VOLCANOES-V2 2.5, card VO-11: volcanic bombs. During a Strombolian burst (and the one burst in six that is a Vulcanian blast)
 * of an ERUPTING stratovolcano with a player within {@value #RANGE} blocks, the server throws 3 to 8 bombs (15 to 40 for a
 * Vulcanian blast) out of the crater at 1 to 2.2 blocks a tick, at most {@value #MAX_LIVE} alive in a level. A bomb is a
 * {@link VolcanicBombEntity} (a custom entity, NOT a vanilla falling block, whose landing places the block and breaks what it lands
 * in without asking anyone); it owns its flight and calls {@link #land} once.
 *
 * <p>The landing is the grief-sensitive part, and all of it goes through the eruption block-write policy ({@link EruptionWrites},
 * 2.6): entities in {@value #HIT_RADIUS} blocks take 6 to 10 damage; an explosion of power {@value #POWER} breaks NO block unless
 * the policy's gates are open ({@code mob_griefing} AND {@code volcano_changes_blocks}), and when they are every block it would
 * break is first passed through the policy (deny box around player builds, the never-replace list, the budget) by
 * {@link BombCalculator}; explosion fire is off; the bomb stays as ONE blackstone block only if the policy allows the write, else
 * it vanishes; a fire block only through {@code mayPlaceFire} on the landing cell.
 *
 * <p>Everything but the glue to a live {@link ServerLevel} is pure: {@link #shotAt} says whether a clock state throws bombs at a
 * tick, {@link #burstFor} turns that and the players near into launches, {@link #land} resolves a landing against an {@link Env}.
 * The tests drive those on fake worlds.
 */
public final class VolcanicBombs {
    private VolcanicBombs() {}

    /** A player must be this near (horizontally, to the crater) for a burst to throw anything. */
    public static final double RANGE = 160;
    public static final int STROMBOLIAN_MIN = 3, STROMBOLIAN_MAX = 8, VULCANIAN_MIN = 15, VULCANIAN_MAX = 40;
    /** Launch speed in blocks a tick. */
    public static final double SPEED_MIN = 1.0, SPEED_MAX = 2.2;
    /** Bombs alive in one level at once. */
    public static final int MAX_LIVE = 40;
    /** Damage to each living entity within {@link #HIT_RADIUS} of the landing point. */
    public static final float DAMAGE_MIN = 6f, DAMAGE_MAX = 10f;
    public static final double HIT_RADIUS = 2.5;
    /** The explosion's power: the blocks it may break are filtered by {@link BombCalculator}; entities take {@link #DAMAGE_MIN} to {@link #DAMAGE_MAX} from the bomb itself, never the explosion's own damage. */
    public static final float POWER = 1.2f;
    /** Of the bombs that land where fire is allowed (the policy says so), this share lands burning instead of staying as stone. */
    public static final double FIRE_CHANCE = .15;
    /** Flight: the vanilla falling block's gravity, and a little drag. */
    public static final double GRAVITY = .04, DRAG = .995;
    /** A bomb that has not landed after this many ticks is discarded (it flew somewhere nothing ticks). */
    public static final int MAX_AGE = 400;
    /** Launch elevation, degrees above the horizon. */
    public static final double ELEVATION_MIN = 55, ELEVATION_MAX = 85;
    /** The edifices near a player are collected this often. */
    static final int REFRESH = 20;
    /** A LevelState that has never refreshed (tick - NEVER would overflow, so it is tested by identity). */
    static final long NEVER = Long.MIN_VALUE;

    /** Whether the near-edifice list is due: never refreshed, the clock went back, or REFRESH ticks passed. */
    static boolean due(long tick, long refreshed) {
        return refreshed == NEVER || tick < refreshed || tick - refreshed >= REFRESH;
    }

    // ---------------------------------------------------------------- when: the burst

    /** One burst that throws bombs: a Vulcanian blast or an ordinary Strombolian burst. */
    public record Shot(boolean vulcanian) {}

    /**
     * Whether the volcano throws bombs at this exact tick. Only a Strombolian eruption has bursts. An eruption the clock runs
     * itself uses the clock's own bursts (so the sky show, VO-10, and the bombs agree); an eruption an operator forced with
     * {@code /volcano set} has no clock bursts, so it gets the same kind of series from the override's start tick.
     */
    public static Shot shotAt(VolcanoClock clock, VolcanoOverrides.View view, long tick) {
        if(view.state() != State.ERUPTING || view.style() != Style.STROMBOLIAN) return null;
        if(!view.overridden()) {
            var burst = clock.burstAtOrAfter(tick);
            return burst != null && burst.tick() == tick ? new Shot(burst.vulcanian()) : null;
        }
        return overrideBurstAt(clock.id(), view.start(), tick);
    }

    private static final long TAG_GAP = 0x4F564252L, TAG_BLAST = 0x4F56424CL, TAG_PLAN = 0x4F565041L;

    static long gap(int id, long start, int j) {
        return VolcanoClock.MINUTE + Math.round(2 * VolcanoClock.MINUTE
                * Noise.unit(Noise.mix(start * 31 + id * 0x9E3779B97F4A7C15L ^ TAG_GAP) + 0x2545F4914F6CDD1DL * (j + 1L)));
    }

    static boolean blast(int id, long start, int j) {
        return Noise.unit(Noise.mix(start * 31 + id * 0xC2B2AE3D27D4EB4FL ^ TAG_BLAST) + 0x165667B19E3779F9L * (j + 1L))
                < 1.0 / VolcanoClock.VULCANIAN_IN;
    }

    /** The burst series of an overridden eruption: gaps of 1 to 3 game minutes from its first tick, one burst in six a blast. */
    static Shot overrideBurstAt(int id, long start, long tick) {
        long t = start;
        for(int j = 0; ; j++) {
            t += gap(id, start, j);
            if(t > tick) return null;
            if(t == tick) return new Shot(blast(id, start, j));
        }
    }

    // ---------------------------------------------------------------- what: the launches

    /** One bomb to throw: where from, how fast (per tick) and how hard it hits. */
    public record Launch(double x, double y, double z, double vx, double vy, double vz, float damage) {
        public double speed() {return Math.sqrt(vx * vx + vy * vy + vz * vz);}
    }

    /** How many bombs the burst wants. */
    public static int wanted(boolean vulcanian, double u) {
        int lo = vulcanian ? VULCANIAN_MIN : STROMBOLIAN_MIN, hi = vulcanian ? VULCANIAN_MAX : STROMBOLIAN_MAX;
        return Math.min(hi, lo + (int) Math.floor(u * (hi - lo + 1)));
    }

    /** How many of {@code wanted} may be thrown with {@code live} bombs alive already. */
    public static int allowed(int wanted, int live) {
        return Math.max(0, Math.min(wanted, MAX_LIVE - live));
    }

    /**
     * The launches of one burst at {@code (cx, cy, cz)} (the crater centre), deterministic from the edifice id and the tick, cut
     * to what the live cap allows.
     */
    public static List<Launch> plan(int edificeId, long tick, boolean vulcanian, int live, double cx, double cy, double cz) {
        long seed = Noise.mix(tick * 0x9E3779B97F4A7C15L + edificeId * 0xC2B2AE3D27D4EB4FL ^ TAG_PLAN);
        int n = allowed(wanted(vulcanian, Noise.unit(seed)), live);
        var out = new ArrayList<Launch>(n);
        for(int k = 0; k < n; k++) {
            long s = seed + 0x2545F4914F6CDD1DL * (k + 1L);
            double speed = vulcanian ? SPEED_MIN + .2 + (SPEED_MAX - SPEED_MIN - .2) * Noise.unit(s + 1)
                    : SPEED_MIN + (SPEED_MAX - SPEED_MIN - .4) * Noise.unit(s + 1);
            double elevation = Math.toRadians(ELEVATION_MIN + (ELEVATION_MAX - ELEVATION_MIN) * Noise.unit(s + 2));
            double azimuth = 2 * Math.PI * Noise.unit(s + 3);
            double r = 3 * Math.sqrt(Noise.unit(s + 4)), a = 2 * Math.PI * Noise.unit(s + 5);
            float damage = DAMAGE_MIN + (DAMAGE_MAX - DAMAGE_MIN) * (float) Noise.unit(s + 6);
            double flat = Math.cos(elevation) * speed;
            out.add(new Launch(cx + r * Math.cos(a), cy + 4 + 3 * Noise.unit(s + 7), cz + r * Math.sin(a),
                    flat * Math.cos(azimuth), Math.sin(elevation) * speed, flat * Math.sin(azimuth), damage));
        }
        return out;
    }

    /** How far, east-west and north-south, a player's offset to the crater is on this planet (WRAPPED planets use the shortest way). */
    @FunctionalInterface
    public interface Delta {
        double of(double target, double from);
    }

    /** Is any player (positions {@code x, z}) within {@link #RANGE} of the crater? */
    public static boolean playerNear(List<double[]> players, double sx, double sz, Delta delta) {
        for(var p : players) {
            double dx = delta.of(sx, p[0]), dz = delta.of(sz, p[1]);
            if(dx * dx + dz * dz <= RANGE * RANGE) return true;
        }
        return false;
    }

    /**
     * Everything a volcano throws at this tick: nothing unless its state throws bombs now AND a player is near the crater.
     * {@code live} is the number of bombs alive in the level.
     */
    public static List<Launch> burstFor(VolcanoClock clock, VolcanoOverrides.View view, long tick, double sx, double sy, double sz,
                                        List<double[]> players, Delta delta, int live) {
        Shot shot = shotAt(clock, view, tick);
        if(shot == null || !playerNear(players, sx, sz, delta)) return List.of();
        return plan(clock.id(), tick, shot.vulcanian(), live, sx, sy, sz);
    }

    // ---------------------------------------------------------------- the landing, against an Env

    /** What the world does for a landing; the live one is {@link LiveEnv}, the tests use a fake. Cell arguments are block coordinates. */
    public interface Env {
        /** Both gates (mob_griefing and volcano_changes_blocks) are open: the explosion may break blocks and the bomb may stay. */
        boolean writesAllowed();

        /** The landing cell holds air (a block may stand there). */
        boolean cellOpen(int x, int y, int z);

        /** Every living entity within {@code radius} of the point takes {@code damage}. */
        void hurt(double x, double y, double z, double radius, float damage);

        /** An explosion of {@code power}, no fire. With {@code blocks} false it breaks nothing; with true it breaks only what the policy passes. */
        void explode(double x, double y, double z, float power, boolean blocks);

        /** May one fire block stand at the cell ({@code EruptionWrites.mayPlaceFire}, and the block can stand there)? */
        boolean mayPlaceFire(int x, int y, int z);

        /** Places a fire block through the policy; anything but OK means nothing was placed. */
        Verdict placeFire(int x, int y, int z);

        /** Places the one blackstone block a bomb leaves, through the policy; anything but OK means nothing was placed. */
        Verdict placeStone(int x, int y, int z);
    }

    /** What became of the bomb. */
    public enum Outcome {
        /** It left nothing behind (the policy refused, the cell was taken, or the gates are closed). */
        VANISHED,
        /** One blackstone block stands where it landed. */
        STAYED,
        /** It landed burning: one fire block, which the policy allowed. */
        BURNING
    }

    /**
     * Resolves one landing. {@code fireRoll} is a uniform draw in [0, 1) that decides whether a landing where fire is allowed
     * burns. The order matters: the explosion first (so the stone it leaves is not blown away), then at most one block.
     */
    public static Outcome land(Env env, double x, double y, double z, float damage, double fireRoll) {
        boolean writes = env.writesAllowed();
        env.hurt(x, y, z, HIT_RADIUS, damage);
        env.explode(x, y, z, POWER, writes);
        if(!writes) return Outcome.VANISHED;
        int cx = (int) Math.floor(x), cy = (int) Math.floor(y), cz = (int) Math.floor(z);
        if(!env.cellOpen(cx, cy, cz)) return Outcome.VANISHED;
        if(fireRoll < FIRE_CHANCE && env.mayPlaceFire(cx, cy, cz) && env.placeFire(cx, cy, cz).ok()) return Outcome.BURNING;
        return env.placeStone(cx, cy, cz).ok() ? Outcome.STAYED : Outcome.VANISHED;
    }

    /** Asked for each block the explosion would break: true if the policy lets it go. */
    @FunctionalInterface
    public interface Gate {
        boolean allows(BlockPos pos, BlockState state);
    }

    /**
     * The explosion's block filter: a block breaks only if the {@link Gate} (the eruption policy: deny box, never-replace list,
     * budget) passes it. Air, fluids and block entities never break. The first answer for a cell stands (a ray tests the same cell
     * again and again, and each asking would otherwise be charged to the budget). The explosion hurts and pushes nobody: the bomb's
     * own 6 to 10 damage is the only damage.
     */
    public static final class BombCalculator extends ExplosionDamageCalculator {
        private final Gate gate;
        private final Map<Long, Boolean> answers = new HashMap<>();

        public BombCalculator(Gate gate) {
            this.gate = gate;
        }

        @Override
        public boolean shouldBlockExplode(Explosion explosion, BlockGetter getter, BlockPos pos, BlockState state, float power) {
            if(state.isAir() || !state.getFluidState().isEmpty() || state.hasBlockEntity()) return false;
            return answers.computeIfAbsent(pos.asLong(), k -> gate.allows(pos.immutable(), state));
        }

        @Override
        public boolean shouldDamageEntity(Explosion explosion, Entity entity) {
            return false;
        }

        @Override
        public float getKnockbackMultiplier(Entity entity) {
            return 0f;
        }
    }

    /** Per volley, remember only the last audible impact and its packet recipients. */
    static final class ImpactSounds {
        private static final class Heard extends WeakReference<Object> {
            final Vec3 position;

            Heard(Object player, Vec3 position) {
                super(player);
                this.position = position;
            }
        }

        private final List<Heard> heard = new ArrayList<>();
        private Vec3 last;
        private long tick;

        <T> boolean repeats(long now, Vec3 hit, List<T> listeners, Function<T, Vec3> position) {
            double separation = last == null ? Double.POSITIVE_INFINITY : last.distanceToSqr(hit);
            if(tick == now && separation <= 32 * 32 && !heard.isEmpty()) {
                boolean covered = true;
                for(int i = 0; i < listeners.size(); i++) {
                    T listener = listeners.get(i);
                    Vec3 p = position.apply(listener);
                    double d = p.distanceToSqr(hit);
                    if(d >= 64 * 64) continue; // ServerLevel's strict packet range
                    Heard previous = i < heard.size() ? heard.get(i) : null;
                    // Fail open for movement, joins or a reordered audience. Keep close or opposite
                    // impacts, and anything closer at feet or up to two blocks above.
                    if(previous == null || !previous.refersTo(listener) || !previous.position.equals(p)
                            || d <= 6 * 6 || separation > d
                            || p.distanceToSqr(last) + 4 * Math.max(0, hit.y - last.y) > d) {
                        covered = false;
                        break;
                    }
                }
                if(covered) return true;
            }
            heard.clear();
            for(T listener : listeners) {
                Vec3 p = position.apply(listener);
                heard.add(p.distanceToSqr(hit) < 64 * 64 ? new Heard(listener, p) : null);
            }
            tick = now;
            last = hit;
            return false;
        }
    }

    /** The live {@link Env}: a bomb landing in a {@link ServerLevel}. */
    static final class LiveEnv implements Env {
        private final ServerLevel level;
        private final Entity bomb;

        LiveEnv(ServerLevel level, Entity bomb) {
            this.level = level;
            this.bomb = bomb;
        }

        @Override
        public boolean writesAllowed() {
            return EruptionWritesLevel.gates(level).writesAllowed();
        }

        @Override
        public boolean cellOpen(int x, int y, int z) {
            return level.getBlockState(new BlockPos(x, y, z)).isAir();
        }

        @Override
        public void hurt(double x, double y, double z, double radius, float damage) {
            var source = level.damageSources().explosion(bomb, null);
            for(LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, new AABB(x, y, z, x, y, z).inflate(radius),
                    e -> e.isAlive() && !e.isSpectator())) {
                e.hurtServer(level, source, damage);
            }
        }

        @Override
        public void explode(double x, double y, double z, float power, boolean blocks) {
            var calculator = new BombCalculator((pos, state) -> EruptionWritesLevel.claim(level, Channel.WRITE, pos).ok());
            level.explode(bomb, level.damageSources().explosion(bomb, null), calculator, x, y, z, power, false,
                    blocks ? Level.ExplosionInteraction.MOB : Level.ExplosionInteraction.NONE);
        }

        @Override
        public boolean mayPlaceFire(int x, int y, int z) {
            var pos = new BlockPos(x, y, z);
            return Blocks.FIRE.defaultBlockState().canSurvive(level, pos) && EruptionWritesLevel.mayPlaceFire(level, pos);
        }

        @Override
        public Verdict placeFire(int x, int y, int z) {
            var pos = new BlockPos(x, y, z);
            Verdict v = EruptionWritesLevel.claimFire(level, pos);
            if(v.ok()) level.setBlock(pos, Blocks.FIRE.defaultBlockState(), EruptionWritesLevel.flags(false));
            return v;
        }

        @Override
        public Verdict placeStone(int x, int y, int z) {
            return EruptionWritesLevel.setBlock(level, new BlockPos(x, y, z), Blocks.BLACKSTONE.defaultBlockState(), Channel.WRITE, false);
        }
    }

    // ---------------------------------------------------------------- the server side: who throws, how many are alive

    /** Per level: the edifices that were near a player at the last refresh, and the bombs alive. */
    static final class LevelState {
        long refreshed = NEVER;
        List<org.realisticworldgen.planet.Volcanoes.Edifice> near = List.of();
        final List<WeakReference<VolcanicBombEntity>> live = new ArrayList<>();
    }

    private static final Map<ServerLevel, LevelState> STATES = new WeakHashMap<>();

    public static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(VolcanicBombs::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            synchronized(STATES) {STATES.clear();}
        });
    }

    private static LevelState state(ServerLevel level) {
        synchronized(STATES) {return STATES.computeIfAbsent(level, l -> new LevelState());}
    }

    /** Bombs alive in the level now (a removed one is forgotten here). */
    static int live(ServerLevel level) {
        var s = state(level);
        s.live.removeIf(ref -> {
            var bomb = ref.get();
            return bomb == null || bomb.isRemoved();
        });
        return s.live.size();
    }

    private static void tick(ServerLevel level) {
        // Fabric fires END_LEVEL_TICK even when game time stands on the launch tick.
        if(level.players().isEmpty() || !level.tickRateManager().runsNormally()) return;
        var world = VolcanoWorlds.of(level);
        if(world == null || world.edifices().isEmpty()) return;
        long tick = level.getGameTime();
        var s = state(level);
        var players = new ArrayList<double[]>();
        for(var p : level.players()) {
            if(!p.isSpectator()) players.add(new double[] {p.getX(), p.getZ()});
        }
        if(players.isEmpty()) return;
        if(due(tick, s.refreshed)) {
            s.refreshed = tick;
            var near = new ArrayList<org.realisticworldgen.planet.Volcanoes.Edifice>();
            for(var e : world.edifices()) {
                if(world.clock(e.id()).activity() != VolcanoClock.Activity.ACTIVE) continue;
                double reach = RANGE + e.radius() + 64;
                for(var p : players) {
                    double dx = world.delta(e.x(), p[0]), dz = world.delta(e.z(), p[1]);
                    if(dx * dx + dz * dz <= reach * reach) {near.add(e); break;}
                }
            }
            s.near = near;
        }
        for(var e : s.near) {
            var clock = world.clock(e.id());
            var view = world.view(e, tick);
            if(shotAt(clock, view, tick) == null) continue;
            var summit = world.summit(e);
            var launches = burstFor(clock, view, tick, summit.x() + .5, summit.y(), summit.z() + .5, players, world::delta, live(level));
            if(launches.isEmpty()) continue;
            throwAll(level, s, launches);
        }
    }

    private static void throwAll(ServerLevel level, LevelState s, List<Launch> launches) {
        var impacts = new ImpactSounds();
        for(var l : launches) {
            var bomb = new VolcanicBombEntity(VolcanicBombEntity.TYPE, level);
            bomb.setPos(l.x(), l.y(), l.z());
            bomb.setDeltaMovement(l.vx(), l.vy(), l.vz());
            bomb.setDamage(l.damage());
            bomb.impacts = impacts;
            if(level.addFreshEntity(bomb)) s.live.add(new WeakReference<>(bomb));
        }
        var first = launches.get(0);
        level.playSound(null, first.x(), first.y(), first.z(), SoundEvents.FIRECHARGE_USE, SoundSource.AMBIENT, 4f, .6f);
    }
}
