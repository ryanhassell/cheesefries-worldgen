package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FlashEvent;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Phase 2, task P2-9: real vanilla lightning bolts from the live atmosphere's flashes, in every planet level whose engine
 * runs ({@link AtmosphereGate#served}). The atmosphere is the only weather, so this is the only source of bolts; the bolt
 * itself is placed by {@link LocalLightningService#strike}.
 *
 * <p><b>Source.</b> Every tick, the flashes with a weather tick in {@code [previous, now)} around every player, from the
 * snapshot's frame pair by the same pair rule as the client ({@link AtmosphereWeatherAdapter#select}) and the one shared
 * generator ({@link WeatherSampler#flashes}): the server, every client and the map see the same flashes. A flash two
 * players both find is struck once ({@link Tracker}: dedupe by cell, 4-tick bucket and position/tick identity).
 *
 * <p><b>Strike.</b> Each cloud-to-ground flash in an entity-ticking chunk goes through {@link LocalLightningService#strike}:
 * vanilla's natural-lightning target search (a rod or a living thing under open sky draws the bolt) and a vanilla
 * {@code LightningBolt} with every vanilla rule (damage, conversions, fire under {@code doFireTick}). Limits, so a violent
 * storm cannot flood the level: at most one bolt per {@value #LEVEL_GAP_TICKS} ticks per level and one per
 * {@value #NEAR_GAP_TICKS} ticks within {@value #NEAR_RADIUS} blocks of any player; excess is dropped, never queued. A
 * strike that fails (no rain under the target, chunk not ticking) does not use up the allowance.
 *
 * <p><b>Time.</b> The window ends at the clock's target weather tick. A jump of more than four steps (sleep, {@code /time
 * add}, catch-up), a backwards clock or a snapshot past its newest frame produces no flashes: the window is re-anchored,
 * never replayed as a burst of strikes.
 */
public final class AtmosphereLightningService {
    private AtmosphereLightningService() {}

    /** At most one bolt per this many game ticks per level. */
    public static final int LEVEL_GAP_TICKS = 20;
    /** At most one bolt per this many game ticks within {@link #NEAR_RADIUS} blocks of any player. */
    public static final int NEAR_GAP_TICKS = 40;
    /** The radius, in blocks, of the near limit. */
    public static final double NEAR_RADIUS = 128;
    /** Flashes are looked for this far around a player: past the farthest entity-ticking column (32 chunks) plus margin. */
    public static final double SEARCH_RADIUS = 640;
    /** A window longer than this many weather ticks is a clock jump, not time passing. */
    public static final long MAX_WINDOW_TICKS = 4L * AtmosState.STEP_TICKS;
    /** Seen-flash keys older than this many weather ticks are forgotten. */
    static final long SEEN_KEEP_TICKS = 400;

    /** The flashes of one query: appends to {@code out} (cleared first). Injected so tests need no frames. */
    @FunctionalInterface
    public interface FlashSource {
        void flashes(double x, double z, double radius, long fromTick, long toTick, List<FlashEvent> out);
    }

    /** Whether a column is in an entity-ticking chunk (injected; a bolt added elsewhere never strikes). */
    @FunctionalInterface
    public interface ChunkFilter {
        boolean ticking(double x, double z);
    }

    /** Places one bolt at a column; true when one was spawned (injected; the level call lives in {@link #strike}). */
    @FunctionalInterface
    public interface Striker {
        boolean strike(double x, double z);
    }

    /** The identity of a flash: the cell, its 4-tick bucket, and the flash's own tick and position. */
    record Key(long cellId, long bucket, long identity) {
        static Key of(FlashEvent f) {
            long h = Double.doubleToLongBits(f.x()) * 31 + Double.doubleToLongBits(f.z());
            h = h * 31 + f.tick();
            return new Key(f.cellId(), Math.floorDiv(f.tick(), 4), h);
        }
    }

    /** Per-level state and the pure decisions: window, dedupe and rate limits. One per level, server thread. */
    public static final class Tracker {
        private long lastWeatherTick = Long.MIN_VALUE;
        private long lastBolt = Long.MIN_VALUE / 2;
        private long lastNearBolt = Long.MIN_VALUE / 2;
        private final Map<Key, Long> seen = new HashMap<>();
        private final List<FlashEvent> buffer = new ArrayList<>();
        private int bolts;
        private int dropped;

        /** Bolts this tracker has spawned. */
        public int bolts() {
            return bolts;
        }

        /** Chunk-eligible cloud-to-ground flashes dropped by a rate limit. */
        public int dropped() {
            return dropped;
        }

        /**
         * The weather window {@code [from, to)} of this tick as {@code {from, to}}, or null when there is none (the first
         * tick, a hold, a clock jump or a backwards clock re-anchor and give no window).
         */
        long[] window(long to, boolean held) {
            long from = lastWeatherTick;
            lastWeatherTick = to;
            if (held || from == Long.MIN_VALUE || to <= from || to - from > MAX_WINDOW_TICKS) return null;
            return new long[] {from, to};
        }

        /** Whether the limits allow a bolt at this game tick; {@code near} is within {@link #NEAR_RADIUS} of a player. */
        boolean allows(long game, boolean near) {
            if (game >= lastBolt && game - lastBolt < LEVEL_GAP_TICKS) return false;
            return !(near && game >= lastNearBolt && game - lastNearBolt < NEAR_GAP_TICKS);
        }

        void record(long game, boolean near) {
            lastBolt = game;
            if (near) lastNearBolt = game;
            bolts++;
        }

        /** True the first time a flash is offered, false after (the same flash found around a second player). */
        boolean firstSight(FlashEvent f) {
            return seen.putIfAbsent(Key.of(f), f.tick()) == null;
        }

        void prune(long weatherTick) {
            if (seen.size() < 64) return;
            Iterator<Map.Entry<Key, Long>> it = seen.entrySet().iterator();
            while (it.hasNext()) if (weatherTick - it.next().getValue() > SEEN_KEEP_TICKS) it.remove();
        }

        /**
         * One tick. Gathers the window's flashes around each player, drops what was seen, and for every cloud-to-ground
         * flash in a ticking chunk spawns a bolt if the limits allow. Returns the number of bolts spawned.
         *
         * @param game        the level's game tick (the rate limits count in game ticks)
         * @param weatherTo   the end of the weather window (the clock's target weather tick)
         * @param held        true when the snapshot is held at the end of its newest pair (no flashes then)
         * @param players     player columns, {@code {x, z}} each
         */
        public int tick(long game, long weatherTo, boolean held, List<double[]> players, FlashSource source,
                        ChunkFilter chunks, Striker striker) {
            long[] w = window(weatherTo, held);
            if (w == null || players.isEmpty()) return 0;
            List<FlashEvent> all = new ArrayList<>();
            for (double[] p : players) {
                source.flashes(p[0], p[1], SEARCH_RADIUS, w[0], w[1], buffer);
                for (FlashEvent f : buffer) if (firstSight(f)) all.add(f);
            }
            all.sort((a, b) -> Long.compare(a.tick(), b.tick()));
            int spawned = 0;
            for (FlashEvent f : all) {
                if (!f.cloudToGround()) continue;
                if (!chunks.ticking(f.x(), f.z())) continue;
                boolean near = nearAPlayer(players, f.x(), f.z());
                if (!allows(game, near)) {
                    dropped++;
                    continue;
                }
                if (striker.strike(f.x(), f.z())) {
                    record(game, near);
                    spawned++;
                }
            }
            prune(weatherTo);
            return spawned;
        }
    }

    static boolean nearAPlayer(List<double[]> players, double x, double z) {
        double r2 = NEAR_RADIUS * NEAR_RADIUS;
        for (double[] p : players) {
            double dx = p[0] - x, dz = p[1] - z;
            if (dx * dx + dz * dz <= r2) return true;
        }
        return false;
    }

    // ---- the Minecraft side -----------------------------------------------------------------------------------------------

    private static final Map<ServerLevel, Tracker> TRACKERS = new WeakHashMap<>();

    public static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(level -> WeatherTickGuard.run(level, "AtmosphereLightningService",
                level.getGameTime(), () -> tick(level)));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            synchronized (TRACKERS) {
                TRACKERS.clear();
            }
        });
    }

    private static void tick(ServerLevel level) {
        if (level.players().isEmpty() || !(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        if (!AtmosphereGate.served(level)) {
            synchronized (TRACKERS) {
                TRACKERS.remove(level);
            }
            return;
        }
        var snapshot = AtmosphereService.snapshot(level);
        if (snapshot == null || snapshot.frameA() == null || snapshot.frameB() == null) return;
        Tracker tracker;
        synchronized (TRACKERS) {
            tracker = TRACKERS.computeIfAbsent(level, l -> new Tracker());
        }
        long weatherTick = WeatherClockService.observe(level).targetWeatherTick();
        WeatherFrame a = snapshot.frameA(), b = snapshot.frameB(), ahead = snapshot.frameAhead();
        boolean useAhead = ahead != null && ahead.sourceId() == b.sourceId() && ahead.step() > b.step();
        var sel = AtmosphereWeatherAdapter.select(a.tick(), b.tick(), useAhead ? ahead.tick() : b.tick(), useAhead, weatherTick);
        WeatherFrame pa = sel.segment() == 0 ? a : b, pb = sel.segment() == 0 ? b : ahead;
        List<double[]> players = new ArrayList<>();
        for (ServerPlayer p : level.players()) {
            if (!p.isSpectator()) players.add(new double[] {p.getX(), p.getZ()});
        }
        PlanetModel model = generator.model();
        tracker.tick(level.getGameTime(), weatherTick, sel.held(), players,
                (x, z, r, from, to, out) -> WeatherSampler.flashes(pa, pb, x, z, r, from, to, out),
                (x, z) -> level.isPositionEntityTicking(new BlockPos((int) Math.floor(x), 0, (int) Math.floor(z))),
                (x, z) -> LocalLightningService.strike(level, model, x, z));
    }
}
