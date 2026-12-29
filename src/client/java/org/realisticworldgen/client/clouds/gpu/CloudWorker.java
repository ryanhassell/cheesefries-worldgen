package org.realisticworldgen.client.clouds.gpu;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudSmoothing;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.FarStormScale;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.client.clouds.source.AtmosphereCloudSource;
import org.realisticworldgen.planet.atmosphere.AtmosCells;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The cloud worker (CLOUD-RENDERER.md 1.1 and 1.4, task CR10): it decides which sky tiles and storm objects to rebuild,
 * captures a {@link SceneSnapshot} for them on the render thread, builds them on one background thread with a style's
 * {@link Mesher}, and hands the finished results back to the render thread.
 *
 * <p><b>Threads.</b> Everything public runs on the render thread except the mesher, which runs on the worker thread with
 * nothing but its {@link Job} and that job's immutable snapshot: no source, no level, no GPU object. The worker thread
 * is one shared single-thread executor ({@link #sharedExecutor()}: daemon, priority {@code MIN_PRIORITY + 1}, a bounded
 * task queue). Each worker instance keeps at most one task in it, so two backends during a style switch take turns job by
 * job.
 *
 * <p><b>The bound.</b> A job is <em>outstanding</em> from submission until the render thread drains its result: queued,
 * running, or finished and waiting. At most {@link #CAPACITY} = 64 are outstanding at once (design 1.4: the worker queue
 * is bounded at 64 tiles), so neither the queue nor the hand-off can grow without bound, even if the render thread stops
 * draining.
 *
 * <p><b>Cycles.</b> {@link #cycle} runs every {@link #CYCLE_TICKS} ticks, when the camera moved
 * {@link SkyTileGrid#RECOMPUTE_BLOCKS} blocks, or on {@link #requestCycle request} ({@link #due}). It
 * <ol>
 *   <li>reprioritises queued mesh jobs and keeps map captures that still overlap the view;</li>
 *   <li>lists the tiles of the three layer groups within the deck range (the field range when larger) around the camera
 *       in each group's cloud space, and the cells within the 26 km storm range;</li>
 *   <li>keeps those that are due: never built, or built at least their interval ago ({@link #tileInterval},
 *       {@link #stormInterval}), and not outstanding;</li>
 *   <li>orders them by priority (below) and takes as many as the bound leaves room for;</li>
 *   <li>captures one snapshot holding the columns of exactly the tiles taken, and queues their jobs on it.</li>
 * </ol>
 * The rest are kept, in order, for {@link #topUp}: between cycles, once the worker has room again, the render thread
 * hands it the next ones on a small snapshot of their own. So the worker's speed, not the cycle rate, limits throughput,
 * and the next cycle replaces whatever is still deferred. Map and mesh jobs take turns when both are ready.
 * A completed map can put newly mapped tiles into the current plan for the next frame's top-up.
 *
 * <p><b>Rebuild priority.</b> Tiles whose nearest point is within {@link #NEAR_RANGE} (the near ring, 2.2 km) rebuild
 * every {@link #NEAR_INTERVAL} ticks (2 s); beyond it the interval grows linearly from {@link #OUTER_MIN_INTERVAL}
 * (10 s) to {@link #OUTER_MAX_INTERVAL} (30 s) at {@link #OUTER_FAR} blocks. Storms rebuild every
 * {@link #STORM_NEAR_INTERVAL} ticks within {@link #STORM_NEAR_RANGE} of their centre and every
 * {@link #STORM_FAR_INTERVAL} beyond (design 1.9). Due objects go to the worker in three bands:
 * <ol>
 *   <li>storms, nearest first (the design never drops a cell, and they are few);</li>
 *   <li>tiles never built, at any distance, nearest first (design 1.4's streaming order; a missing tile is a hole in
 *       the sky, which is worse than a stale one);</li>
 *   <li>rebuilds of built tiles, most overdue <em>relative to their interval</em> first: by
 *       {@code (tick - due) / interval} with {@code due = lastBuilt + interval}, largest first (ties nearest first).</li>
 * </ol>
 * No band can starve the next. Storms are few. Holes run out: each tile is fresh once. And within the rebuilds a tile's
 * relative lateness grows without bound while it waits and drops to zero when it is built, so every tile is rebuilt in
 * turn. A full sky asks more than one worker thread builds (about 13 builds per tick at the default Cloud Distance against
 * about 2 for style A); the rebuilds then settle where every tile is late by the same multiple of its interval, so each
 * rebuild period stretches by the same factor (demand / throughput). The near ring keeps its lead and nothing is frozen
 * for good: simulated at 2 builds per tick, the whole default sky (4,371 tiles) is first built by tick 2,266, and after
 * that the worst rebuild gap is 320 ticks in the near ring and 4,395 beyond it. An earlier order (near ring before holes,
 * nearest first) froze everything beyond about 2 km below 2.8 builds per tick.
 *
 * <p><b>Hand-off.</b> {@link #drain} gives the render thread the finished results in completion order. A result from
 * before a {@link #reset} (source, level or style change) is dropped and counted, never delivered. A mesher failure is
 * counted and not delivered; the object is retried at its normal interval, not at once.
 *
 * <p>Tile keys are {@link SkyTileGrid#id}; storm keys are {@link #stormKey}, in a range no tile key uses, so both share one
 * {@link TileStore}. No numeric input throws: non-finite values are replaced by the snapshot and counted there.
 *
 * @param <R> what the mesher builds (a {@link PackedTile} for styles A and B; packed fields for style C)
 */
public final class CloudWorker<R> implements AutoCloseable {
    /** Outstanding jobs at most. */
    public static final int CAPACITY = 64;
    /** Ticks between cycles. */
    public static final long CYCLE_TICKS = 20;
    /** The near ring's reach in blocks, and its rebuild interval in ticks (2 s). */
    public static final double NEAR_RANGE = 2200;
    public static final long NEAR_INTERVAL = 40;
    /** Outer tiles: the interval grows from 10 s just beyond the near ring to 30 s at {@link #OUTER_FAR} blocks. */
    public static final long OUTER_MIN_INTERVAL = 200;
    public static final long OUTER_MAX_INTERVAL = 600;
    public static final double OUTER_FAR = 16_000;
    /** Storms within this many blocks rebuild every {@link #STORM_NEAR_INTERVAL} ticks, the rest every
     *  {@link #STORM_FAR_INTERVAL}. */
    public static final double STORM_NEAR_RANGE = 5_000;
    public static final long STORM_NEAR_INTERVAL = 40;
    public static final long STORM_FAR_INTERVAL = 200;
    /** A tile or storm not listed by a cycle for this many ticks is forgotten (its key is reported as expired). */
    public static final long UNSEEN_TICKS = 200;
    /** Tasks the shared executor holds waiting at most: one per worker instance, with room for a style switch. */
    public static final int EXECUTOR_QUEUE = 16;
    /** {@link #topUp} waits until at least this many slots are free (or enough for everything deferred). */
    public static final int TOP_UP_MIN_FREE = 16;
    /**
     * Jobs a live source's cycle or top-up hands to one snapshot at most (CR22): a column of the atmosphere costs about 4
     * microseconds on the render thread (the sampler plus the slew), so four tiles of 13 x 13 columns are about 2.7 ms, under
     * the 3 ms a frame may spend capturing. The rest stay in the plan for the next frame's top-up.
     */
    public static final int LIVE_JOBS_PER_CALL = 4;

    /** How many of {@code due} jobs one capture takes with {@code free} slots: all that fit, and at most {@link #LIVE_JOBS_PER_CALL} when live. */
    public static int jobsPerCall(boolean live, int free, int due) {
        int take = Math.max(0, Math.min(free, due));
        return live ? Math.min(take, LIVE_JOBS_PER_CALL) : take;
    }

    /**
     * CM-3 (CLOUD-MAP.md 2.3): a map-driven tile is rebuilt only when its map region changed (or its level did), and then at
     * most once per this many ticks. It is the length of a hand-over fade ({@link CloudSmoothing#FADE_IN_TICKS}), so a
     * rebuild never lands on the fade of the last one (the object layer drops such a rebuild).
     */
    public static final long DIRTY_FLOOR_TICKS = 60;
    /** Tiles whose nearest point is within {@link #NEAR_RANGE} refresh their map target this often (2 s), the rest every 8 s. */
    public static final long MAP_NEAR_INTERVAL = 40, MAP_OUTER_INTERVAL = 160;
    /** Column nodes one render-thread capture slice takes at most: about 1.0 ms at 4 microseconds a node. */
    public static final int MAP_NODE_BUDGET = 250;
    /**
     * A tile with more nodes than this (a near tile, 169) is captured in bands of whole rows of about this many nodes, one band
     * a slice, so no single slice runs much past 0.3 ms (a whole near tile took 0.9 ms on average and 4 ms at worst).
     */
    public static final int MAP_BAND_NODES = 52;
    /** MAP jobs outstanding at most (each slice is one job; the time budget, not this, paces the captures). */
    public static final int MAX_MAP_JOBS = 24;
    /** Render-thread capture time one frame may spend on MAP slices, nanoseconds (0.8 ms; the design says 1.0, the rest is room for a slice that runs long). */
    public static final long MAP_CAPTURE_BUDGET_NANOS = 800_000L;
    /** Frames kept for the capture-time percentile. */
    private static final int CAPTURE_FRAMES = 1200;

    private static final long NEVER = Long.MIN_VALUE;
    /** Top two bits set: no {@link SkyTileGrid#id} has them (its group is 0 to 2). */
    private static final long STORM_TAG = 3L << 62;
    private static final long STORM_MASK = (1L << 62) - 1;
    /** MAP job keys: the storm tag with bit 61 set, a range no tile key and (but for a 2^-61 hash) no storm key uses. */
    private static final long MAP_TAG = STORM_TAG | (1L << 61);

    /** A tile of a layer group, or a storm object. */
    public enum Kind {TILE, STORM, MAP}

    /**
     * One build. {@code tile} is set for a tile and {@code cell} for a storm. {@code distance} is the tile's nearest
     * horizontal distance in its group's cloud space, or the storm centre's distance from the camera. {@code fresh} is
     * true for an object never built since the last reset.
     */
    public record Job(Kind kind, long key, SkyTileGrid.TileKey tile, CloudCell cell, double distance, boolean fresh,
                      long plannedTick, long generation, SceneSnapshot snapshot) {}

    /** Builds one job on the worker thread. It may read only the job and its snapshot. */
    @FunctionalInterface
    public interface Mesher<R> {
        R build(Job job) throws Exception;

        /** CM-3: true when tiles are built from a cloud map: no timer rebuilds, dirty-driven (see the class comment). */
        default boolean mapDriven() {
            return false;
        }

        /** Fair clouds belong to their centre tile but can reach past its boundary. */
        default double cumulusReach() {
            return 0;
        }

        /** Map-driven: whether the tile's map region changed since its last build started (any thread). */
        default boolean tileDirty(long tileId) {
            return false;
        }

        /** Map-driven: whether a MAP job has evaluated the tile (a tile is not built before; any thread). */
        default boolean tileMapped(long tileId) {
            return true;
        }

        /** Map-driven: whether the level the tile was built at is no longer the one the camera now asks for. */
        default boolean levelStale(SkyTileGrid.TileKey key, double cloudCamX, double cloudCamZ) {
            return false;
        }

        /** Deck meshers also need the camera's current altitude, even at a fixed horizontal position. */
        default boolean levelStale(SkyTileGrid.TileKey key, double cloudCamX, double camY, double cloudCamZ) {
            return levelStale(key, cloudCamX, cloudCamZ);
        }

        /** Map-driven: marks a tile dirty (its last rebuild was dropped before it reached the screen). */
        default void markDirty(long tileId) {}

        /** Clears CPU tile state between builds, on the caller if idle or the worker after an in-flight reset. */
        default void mapForget() {}
    }

    /** A finished build, handed to the render thread. {@code output} is whatever the mesher returned (may be null). */
    public record Result<R>(Job job, R output) {}

    /**
     * What one cycle did. {@code visible} lists the keys of every tile and storm in range (for {@link TileStore#markSeen});
     * {@code expired} the keys forgotten this cycle. The arrays belong to the caller.
     */
    public record Cycle(SceneSnapshot snapshot, int due, int submitted, int deferred, long[] visible, long[] expired) {}

    /** Priority bands (see the class comment). */
    static final int BAND_STORM = 0, BAND_FRESH = 1, BAND_REBUILD = 2;

    /**
     * A due object being ordered: its band and its order within the band, smallest first (the distance, or for a rebuild
     * minus its lateness relative to its interval).
     */
    record Candidate(Job job, int band, double order) {}

    /** By band, then the band's order, then distance, never-built first, and key. */
    static final Comparator<Candidate> PRIORITY = Comparator
            .comparingInt(Candidate::band)
            .thenComparingDouble(Candidate::order)
            .thenComparingDouble(c -> c.job().distance())
            .thenComparing(c -> !c.job().fresh())
            .thenComparingLong(c -> c.job().key());

    /** The band of a due object. */
    static int band(Kind kind, boolean fresh) {
        if (kind == Kind.STORM) {
            return BAND_STORM;
        }
        return fresh ? BAND_FRESH : BAND_REBUILD;
    }

    private record Done(Job job, Object output, boolean failed) {}

    private static final class Schedule {
        long lastBuilt = NEVER;
        boolean delivered;
        // A first sample can be narrower than a single storm voxel.
        double firstRadius;
        /** The tick the tile's map target was last captured (map-driven). */
        long lastMapped = NEVER;
        // A capture remains in flight through the last band and until its MAP result is drained.
        boolean mapping;
        long visibleCycle;
        double waitingDistance;
        long lastSeen;
        /** Set by {@link #invalidate}, cleared when a new job for the object is submitted. */
        boolean invalidated;
    }

    private final Mesher<R> mesher;
    private final Executor executor;

    // Guarded by lock: the queue, the running job, the finished results, the outstanding keys and the pump flag.
    private final Object lock = new Object();
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private final ArrayDeque<Job> maps = new ArrayDeque<>();
    private boolean mapTurn = true;
    private final ArrayDeque<Done> finished = new ArrayDeque<>();
    private final Set<Long> outstandingKeys = new HashSet<>();
    private Job running;
    private boolean pumpActive;
    private long generation;
    private int maxOutstanding;
    private long failures;
    private Throwable firstFailure;

    // Render thread only.
    private final Map<Long, Schedule> schedule = new HashMap<>();
    private long lastSourceId;
    private boolean haveSource;
    private long lastCycleTick = NEVER;
    private boolean cycleHasSource;
    private SceneSnapshot.View lastView;
    private double lastFadeEnd;
    private boolean cycleRequested;
    private boolean closed;
    /** The due objects the last cycle deferred, in priority order, for {@link #topUp}. */
    private final ArrayDeque<Job> plan = new ArrayDeque<>();
    /** First meshes made eligible by MAP results since the cycle. Keep them ahead of ordinary rebuilds. */
    private final ArrayDeque<Job> firstMeshes = new ArrayDeque<>();
    private List<CloudCell> lastCells = List.of();
    private long cycles, topUps, submitted, deferred, superseded, completed, stale, rejectedPumps;
    /** Map-driven: tiles whose target is due, in capture order, and the capture and MAP job statistics. */
    private final ArrayDeque<MapCandidate> mapPlan = new ArrayDeque<>();
    /** A near tile being captured in bands over several slices, and the generation it started under (CM-7). */
    private SceneSnapshot.TileColumns.Builder band;
    private long bandGen, bandKey;
    private int mapOutstanding;
    private long mapSeq, mapSubmitted, mapDone, captures, captureNodes;
    private long captureNanos, captureMaxNanos;
    private int captureMaxNodes, captureMaxTiles;
    private final long[] frameCaptureNanos = new long[CAPTURE_FRAMES];
    private int frameCaptureCount;
    private long worstLateTicks, lastFillNanos, maxFillNanos, fillStart = -1;
    private long mapWorkerNanos;

    /** A tile whose map target is due, ordered unmapped first, then most overdue, then nearest. */
    record MapCandidate(SkyTileGrid.TileKey tile, long key, double distance, boolean unmapped, double lateness) {}

    /** A worker on the shared executor. */
    public CloudWorker(Mesher<R> mesher) {
        this(mesher, sharedExecutor());
    }

    /** A worker on a given executor (tests pass a manual one). */
    public CloudWorker(Mesher<R> mesher, Executor executor) {
        if (mesher == null || executor == null) {
            throw new IllegalArgumentException("a cloud worker needs a mesher and an executor");
        }
        this.mesher = mesher;
        this.executor = executor;
    }

    /** The one cloud worker thread: a daemon at {@code MIN_PRIORITY + 1}, with a bounded queue. Idle for 30 s, it exits. */
    public static Executor sharedExecutor() {
        return Shared.EXECUTOR;
    }

    private static final class Shared {
        static final ThreadPoolExecutor EXECUTOR = create();

        private static ThreadPoolExecutor create() {
            ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(EXECUTOR_QUEUE), runnable -> {
                Thread thread = new Thread(runnable, "rwg-cloud-worker");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY + 1);
                return thread;
            });
            executor.allowCoreThreadTimeOut(true);
            return executor;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Render thread
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Whether a cycle is due at {@code tick}: never cycled, requested, {@link #CYCLE_TICKS} ticks since the last one, the
     * clock went back, the cloud edge moved, or the camera moved {@link SkyTileGrid#RECOMPUTE_BLOCKS} blocks.
     * A non-finite camera counts as moved.
     */
    public boolean due(long tick, double camX, double camZ) {
        if (closed) {
            return false;
        }
        if (lastCycleTick == NEVER || cycleRequested || tick < lastCycleTick || tick - lastCycleTick >= CYCLE_TICKS
                || CloudDistanceFade.needsReplan(lastFadeEnd)) {
            return true;
        }
        double dx = camX - lastView.camX();
        double dz = camZ - lastView.camZ();
        return !(dx * dx + dz * dz < SkyTileGrid.RECOMPUTE_BLOCKS * SkyTileGrid.RECOMPUTE_BLOCKS);
    }

    /** Asks for a cycle at the next {@link #due} check (a style or detail switch wants its near tiles now). */
    public void requestCycle() {
        cycleRequested = true;
    }

    /**
     * Runs one cycle (see the class comment) and returns what it did. A source whose {@link CloudSource#sourceId} changed
     * resets the worker first. A source that is not {@link CloudSource#ready ready} plans nothing. Render thread only;
     * this is the only method that calls the source.
     */
    public Cycle cycle(CloudSource source, SceneSnapshot.View view, GroundSnapshot ground) {
        if (closed || source == null) {
            return new Cycle(SceneSnapshot.empty(view, ground), 0, 0, 0, new long[0], new long[0]);
        }
        long id = source.sourceId();
        if (haveSource && id != lastSourceId) {
            reset();
        }
        haveSource = true;
        lastSourceId = id;
        cycles++;
        cycleRequested = false;
        // Jobs still queued are withdrawn and planned again below with this cycle's data.
        synchronized (lock) {
            // Captured MAP jobs keep their order. Only unstarted mesh work is reprioritised.
            superseded += queue.size();
            for (Job job : queue) outstandingKeys.remove(job.key());
            queue.clear();
        }
        // The snapshot sanitises the view; plan from the same numbers it will hold.
        SceneSnapshot.View v = SceneSnapshot.sanitize(view);
        long tick = v.gameTick();
        lastCycleTick = tick;
        lastView = v;
        lastFadeEnd = CloudDistanceFade.fadeEnd();

        boolean live = source.live();
        boolean mapDriven = mesher.mapDriven();
        List<MapCandidate> mapCandidates = new ArrayList<>();
        List<CloudCell> cells = new ArrayList<>();
        cycleHasSource = source.ready();
        if (cycleHasSource) {
            source.cells(v.camX(), v.camZ(), SceneSnapshot.STORM_RANGE, cells);
        }
        Set<Long> busy;
        long gen;
        boolean mapCurrent;
        synchronized (lock) {
            busy = new HashSet<>(outstandingKeys);
            gen = generation;
            mapCurrent = running == null || running.generation() == gen;
        }

        List<Candidate> candidates = new ArrayList<>();
        List<Long> visible = new ArrayList<>();
        if (cycleHasSource) {
            for (int group = 0; group < SkyTileGrid.GROUPS; group++) {
                // Only low tiles own cumulus. The draw still uses the unpadded per-pixel edge.
                double field = v.fieldRange();
                if (group == CloudSource.GROUP_LOW && field > 0 && lastFadeEnd > 0) field += mesher.cumulusReach();
                double tileRange = Math.max(field, v.deckRange());
                SceneSnapshot.Drift drift = v.drift(group);
                for (SkyTileGrid.Entry e : SkyTileGrid.coverage(group, v.camX() - drift.x(), v.camZ() - drift.z(),
                        tileRange, tileRange, 0)) {
                    long key = SkyTileGrid.id(e.key());
                    if (mapDriven) {
                        considerMapTile(key, e.key(), e.distance(), v.camX() - drift.x(), v.camZ() - drift.z(), tick, gen,
                                busy, candidates, mapCandidates, visible, mapCurrent);
                        continue;
                    }
                    consider(Kind.TILE, key, e.key(), null, e.distance(), live, tick, gen, busy,
                            candidates, visible);
                }
            }
            for (CloudCell cell : cells) {
                if (cell == null) {
                    continue;
                }
                double dx = cell.x() - v.camX(), dz = cell.z() - v.camZ();
                double d = Math.hypot(dx, dz);
                if (!Double.isFinite(d)) {
                    continue;
                }
                // The cloud distance fade: a storm with no part inside the fade end is never planned, built or drawn.
                if (outsideFade(cell, dx, dz, d)) {
                    continue;
                }
                consider(Kind.STORM, stormKey(cell.id()), null, cell, d, live, tick, gen, busy,
                        candidates, visible);
            }
        }
        if (mapDriven && cycleHasSource) discardDistantCaptures();
        candidates.sort(PRIORITY);
        int dueCount = candidates.size();
        mapPlan.clear();
        mapCandidates.sort(Comparator.comparing((MapCandidate c) -> !c.unmapped())
                .thenComparing(Comparator.comparingDouble(MapCandidate::lateness).reversed())
                .thenComparingDouble(MapCandidate::distance));
        mapPlan.addAll(mapCandidates);
        mapStep(source, v, ground);
        // Captures just queued MAP work against the same 64 slots. Count it before reserving mesh jobs.
        int take = jobsPerCall(live, CAPACITY - outstanding(), dueCount);
        List<Job> chosen = new ArrayList<>(take);
        plan.clear();
        firstMeshes.clear();
        for (int i = 0; i < dueCount; i++) {
            (i < take ? chosen : plan).add(candidates.get(i).job());
        }
        SceneSnapshot snapshot = submit(source, v, ground, cells, chosen);
        deferred += dueCount - take;
        lastCells = cells;

        long[] expired = expire(tick);
        long[] seen = new long[visible.size()];
        for (int i = 0; i < seen.length; i++) {
            seen[i] = visible.get(i);
        }
        return new Cycle(snapshot, dueCount, take, dueCount - take, seen, expired);
    }

    // Packed storm meshes widen about the cell centre at draw time. The tip of
    // a downshear anvil can be fully visible before its raw radius reaches us.
    private static boolean outsideFade(CloudCell cell, double dx, double dz, double distance) {
        double reach = cell.anvilRadius();
        if (!CloudDistanceFade.cellBeyond(distance, Math.max(cell.r(), reach))) return false;
        if (!(reach > 0) || cell.kind() == CloudCell.KIND_FAIR_CUMULUS) return true;

        // Enclose the anvil about the midpoint of StormVolume's ellipse. 0.60
        // covers the wobbled 0.57 semi-axis and the puffy lobe centres. Allow
        // a half-diagonal of the coarsest 192-block cell or a puffy lobe.
        double offset = .5 * (StormVolume.ANVIL_DOWNSHEAR - StormVolume.ANVIL_UPWIND) * reach;
        double radius = .60 * reach + Math.max(136, .08 * cell.r() + 16);
        if (CloudDistanceFade.cellBeyond(distance, Math.sqrt(FarStormScale.E_MAX) * (offset + radius))) return true;
        double width = FarStormScale.horizontalFactor(FarStormScale.factor(distance));
        if (CloudDistanceFade.cellBeyond(distance, width * (offset + radius))) return true;

        // Match StormVolume's direction fallback and keep distant upwind and
        // crosswind cells out of the worker queue.
        double x = cell.anvilDirX(), z = cell.anvilDirZ();
        double length = Math.hypot(x, z);
        if (!(length > 1e-12) || !Double.isFinite(length)) {
            x = 1;
            z = 0;
            length = 1;
        }
        double shift = offset * width / length;
        return CloudDistanceFade.cellBeyond(Math.hypot(dx + x * shift, dz + z * shift), radius * width);
    }

    /**
     * Between cycles (render thread, every frame is fine): when the worker has room for at least
     * {@link #TOP_UP_MIN_FREE} jobs, or for everything left, hands it the next due objects the last cycle had to defer,
     * in priority order, on a new snapshot of just their tiles. So the worker's throughput, not the cycle rate, limits how
     * much is rebuilt. Returns the number submitted. Also notices the first packet after an empty cycle.
     */
    public int topUp(CloudSource source, SceneSnapshot.View view, GroundSnapshot ground) {
        if (closed || source == null) {
            return 0;
        }
        if (!cycleHasSource) {
            if (source.ready()) requestCycle();
            return 0;
        }
        if ((!mapPlan.isEmpty() || band != null) && source.sourceId() == lastSourceId && source.ready()) {
            mapStep(source, SceneSnapshot.sanitize(view), ground);
        }
        if (planned() == 0) {
            return 0;
        }
        int free;
        Set<Long> busy;
        synchronized (lock) {
            free = CAPACITY - outstanding();
            busy = new HashSet<>(outstandingKeys);
        }
        if (free <= 0 || free < Math.min(TOP_UP_MIN_FREE, planned())) {
            return 0;
        }
        if (source.sourceId() != lastSourceId || !source.ready()) {
            return 0;
        }
        List<Job> chosen = new ArrayList<>();
        int cap = jobsPerCall(source.live(), free, Integer.MAX_VALUE);
        while (chosen.size() < cap && planned() > 0) {
            Job next = nextPlanned();
            if (!busy.contains(next.key()) && schedule.containsKey(next.key())) {
                chosen.add(next);
            }
        }
        if (chosen.isEmpty()) {
            return 0;
        }
        topUps++;
        submit(source, SceneSnapshot.sanitize(view), ground, lastCells, chosen);
        return chosen.size();
    }

    // At short Cloud Distance a whole fade band can fit inside the usual
    // 96-block movement threshold. Plan on this frame's pose, not the next
    // one: a quick reversal could otherwise keep replanning the wrong side.
    public boolean due(long tick, double camX, double camZ, SceneSnapshot.Drift low, SceneSnapshot.Drift mid,
                       SceneSnapshot.Drift high) {
        if (due(tick, camX, camZ)) return true;
        // During a slider fade the old pose was planned at a different radius.
        // Check newly visible tiles before the next full fade-band replan.
        double r = CloudDistanceFade.fadeEnd();
        // While the slider grows, travel and edge expansion can each spend just under
        // 96 blocks before the ordinary replan. Together they can cross a whole fade band.
        double reach = SkyTileGrid.RECOMPUTE_BLOCKS * (r > lastFadeEnd ? 2 : 1);
        // The cloud-space edge can also move into the camera under the steering wind.
        // Allow a cycle of drift before ruling out a crossing, even at a fixed slider value.
        reach += CYCLE_TICKS * AtmosphereCloudSource.MAX_WIND_MS / AtmosphereCloudSource.MPS_PER_BLOCK_TICK;
        if (closed || !cycleHasSource || !(r > 0) || r - CloudDistanceFade.fadeStart(r) >= reach
                || !mesher.mapDriven()) return false;
        for (int g = 0; g < SkyTileGrid.GROUPS; g++) {
            SceneSnapshot.Drift drift = g == 0 ? low : g == 1 ? mid : high;
            if (drift == null) drift = SceneSnapshot.Drift.ZERO;
            double x = camX - drift.x(), z = camZ - drift.z();
            var old = lastView.drift(g);
            double ox = lastView.camX() - old.x(), oz = lastView.camZ() - old.z();
            if (x == ox && z == oz && r <= lastFadeEnd) continue;
            // Test the same owner footprint as cycle, including during a slider fade.
            double margin = g == CloudSource.GROUP_LOW ? mesher.cumulusReach() : 0;
            double radius = r + margin;
            int x1 = SkyTileGrid.tileIndex(x + radius), z1 = SkyTileGrid.tileIndex(z + radius);
            for (int tx = SkyTileGrid.tileIndex(x - radius); tx <= x1; tx++) {
                for (int tz = SkyTileGrid.tileIndex(z - radius); tz <= z1; tz++) {
                    var tile = new SkyTileGrid.TileKey(g, tx, tz);
                    if (SkyTileGrid.horizontalDistance(tile, ox, oz) < lastFadeEnd + margin
                            || SkyTileGrid.horizontalDistance(tile, x, z) >= radius) continue;
                    Schedule s = schedule.get(SkyTileGrid.id(tile));
                    // A cut can cancel an unsent tile. Retry it on return, but
                    // never keep replacing a busy worker's plan on a rapid reversal.
                    if (s == null || (!s.delivered && s.visibleCycle != cycles && band == null
                            && mapPlan.isEmpty() && planned() == 0 && outstanding() == 0)) return true;
                }
            }
        }
        return false;
    }

    private Job nextPlanned() {
        Job head = plan.peekFirst();
        Job first = firstMeshes.peekFirst();
        if (head == null || first != null && head.kind() == Kind.TILE
                && (!head.fresh() || first.distance() < head.distance())) {
            return firstMeshes.removeFirst();
        }
        return plan.removeFirst();
    }

    /** Captures one snapshot for the chosen jobs' tiles and queues the jobs on it. */
    private SceneSnapshot submit(CloudSource source, SceneSnapshot.View v, GroundSnapshot ground, List<CloudCell> cells,
                                 List<Job> chosen) {
        List<SkyTileGrid.TileKey> tiles = new ArrayList<>();
        for (Job job : chosen) {
            if (job.kind() == Kind.TILE) {
                tiles.add(job.tile());
            }
        }
        SceneSnapshot snapshot = SceneSnapshot.capture(source, v, tiles, ground, cells);
        long gen;
        synchronized (lock) {
            gen = generation;
        }
        List<Job> jobs = new ArrayList<>(chosen.size());
        for (Job c : chosen) {
            jobs.add(new Job(c.kind(), c.key(), c.tile(), c.cell(), c.distance(), c.fresh(), c.plannedTick(), gen,
                    snapshot));
            Schedule s = schedule.get(c.key());
            if (s != null) {
                s.invalidated = false;
            }
        }
        submitted += jobs.size();
        synchronized (lock) {
            for (Job job : jobs) {
                queue.addLast(job);
                outstandingKeys.add(job.key());
            }
            maxOutstanding = Math.max(maxOutstanding, outstanding());
        }
        kick();
        return snapshot;
    }

    /**
     * Map-driven tile (CLOUD-MAP.md 2.3): no timer. It is built when fresh (and a MAP job has evaluated it), or when its
     * map region is dirty or its level is stale, at most once per {@link #DIRTY_FLOOR_TICKS}. Its map target is refreshed
     * by MAP jobs on {@link #MAP_NEAR_INTERVAL} / {@link #MAP_OUTER_INTERVAL}.
     */
    private void considerMapTile(long key, SkyTileGrid.TileKey tile, double distance, double cloudCamX, double cloudCamZ,
                                 long tick, long gen, Set<Long> busy, List<Candidate> candidates,
                                 List<MapCandidate> mapCandidates, List<Long> visible, boolean mapCurrent) {
        visible.add(key);
        Schedule s = schedule.computeIfAbsent(key, k -> new Schedule());
        s.lastSeen = tick;
        s.visibleCycle = cycles;
        s.waitingDistance = -1;
        boolean mapped = mapCurrent && mesher.tileMapped(key);
        long every = distance > NEAR_RANGE ? MAP_OUTER_INTERVAL : MAP_NEAR_INTERVAL;
        if (!s.mapping && (s.lastMapped == NEVER || !mapped || tick < s.lastMapped || tick - s.lastMapped >= every)) {
            double late = s.lastMapped == NEVER || tick < s.lastMapped ? 0 : (double) (tick - s.lastMapped - every) / every;
            mapCandidates.add(new MapCandidate(tile, key, distance, !mapped, late));
        }
        if (busy.contains(key)) return;
        if (!mapped) {
            if (s.lastBuilt == NEVER) {
                s.waitingDistance = distance;
            }
            return;
        }
        boolean fresh = s.lastBuilt == NEVER;
        if (fresh || tick < s.lastBuilt || (tick - s.lastBuilt >= DIRTY_FLOOR_TICKS
                && (mesher.tileDirty(key) || mesher.levelStale(tile, cloudCamX, lastView.camY(), cloudCamZ)))) {
            candidates.add(candidate(new Job(Kind.TILE, key, tile, null, distance, fresh, tick, gen, null), s.lastBuilt,
                    DIRTY_FLOOR_TICKS));
        }
    }

    /**
     * Captures the targets of the next due tiles on the render thread, within about {@link #MAP_NODE_BUDGET} column nodes
     * (1.0 ms) and queues them as one MAP job; at most {@link #MAX_MAP_JOBS} are outstanding. Returns the tiles taken.
     */
    private int mapStep(CloudSource source, SceneSnapshot.View v, GroundSnapshot ground) {
        if (mapPlan.isEmpty() && band == null) {
            noteFill(false);
            return 0;
        }
        noteFill(true);
        // Time-sliced capture: slices of at most MAP_NODE_BUDGET nodes until the frame's 1.0 ms is spent (the measured
        // slice is about 8 us a capture, far under the old 4 us a node guess, so one slice a frame starved the plan).
        long start = System.nanoTime();
        long avg = 0;
        int slices = 0, total = 0;
        while (!mapPlan.isEmpty() || band != null) {
            long spent = System.nanoTime() - start;
            if (slices > 0 && spent + avg > MAP_CAPTURE_BUDGET_NANOS) {
                break;
            }
            int got = mapSlice(source, v, ground);
            if (got == 0) {
                break;
            }
            total += got;
            slices++;
            avg = (System.nanoTime() - start) / slices;
        }
        if (slices > 0) {
            long took = System.nanoTime() - start;
            frameCaptureNanos[frameCaptureCount++ % CAPTURE_FRAMES] = took;
        }
        noteFill(!mapPlan.isEmpty());
        return total;
    }

    /** Tracks how long unmapped (joined or teleported) tiles wait: from the first plan holding one to the plan holding none. */
    private void noteFill(boolean pending) {
        boolean unmapped = pending && mapPlan.stream().anyMatch(MapCandidate::unmapped);
        long now = System.nanoTime();
        if (unmapped && fillStart < 0) {
            fillStart = now;
        } else if (!unmapped && fillStart >= 0) {
            lastFillNanos = now - fillStart;
            maxFillNanos = Math.max(maxFillNanos, lastFillNanos);
            fillStart = -1;
        }
    }

    /** One capture slice: up to {@link #MAP_NODE_BUDGET} column nodes queued as one MAP job. Returns the tiles taken. */
    private int mapSlice(CloudSource source, SceneSnapshot.View v, GroundSnapshot ground) {
        long gen;
        synchronized (lock) {
            if (CAPACITY - outstanding() <= 0 || mapOutstanding >= MAX_MAP_JOBS) {
                return 0;
            }
            gen = generation;
        }
        if (band != null || !mapPlan.isEmpty() && mapNodes(mapPlan.peekFirst().distance()) > MAP_BAND_NODES) {
            return bandSlice(source, v, ground, gen);
        }
        List<SkyTileGrid.TileKey> take = new ArrayList<>();
        int nodes = 0;
        while (!mapPlan.isEmpty()) {
            MapCandidate c = mapPlan.peekFirst();
            int n = mapNodes(c.distance());
            if (!take.isEmpty() && (nodes + n > MAP_NODE_BUDGET || n > MAP_BAND_NODES)) {
                break;
            }
            mapPlan.pollFirst();
            Schedule s = schedule.get(c.key());
            if (s == null) {
                continue;
            }
            if (s.lastMapped != NEVER && v.gameTick() >= s.lastMapped) {
                long every = c.distance() > NEAR_RANGE ? MAP_OUTER_INTERVAL : MAP_NEAR_INTERVAL;
                worstLateTicks = Math.max(worstLateTicks, v.gameTick() - s.lastMapped - every);
            }
            s.mapping = true;
            s.lastMapped = v.gameTick();
            take.add(c.tile());
            nodes += n;
        }
        if (take.isEmpty()) {
            return 0;
        }
        long t0 = System.nanoTime();
        SceneSnapshot snapshot = SceneSnapshot.capture(source, v, take, ground, List.of());
        long took = System.nanoTime() - t0;
        captures++;
        captureNodes += nodes;
        captureNanos += took;
        if (took > captureMaxNanos) {
            captureMaxNanos = took;
            captureMaxNodes = nodes;
            captureMaxTiles = take.size();
        }
        queueMapJob(snapshot, v, gen);
        return take.size();
    }

    private void queueMapJob(SceneSnapshot snapshot, SceneSnapshot.View v, long gen) {
        Job job = new Job(Kind.MAP, MAP_TAG | (mapSeq++ & (1L << 60) - 1), null, null, 0, false, v.gameTick(), gen, snapshot);
        mapSubmitted++;
        synchronized (lock) {
            maps.addLast(job);
            outstandingKeys.add(job.key());
            mapOutstanding++;
            maxOutstanding = Math.max(maxOutstanding, outstanding());
        }
        kick();
    }

    /**
     * CM-7: one band of a near tile's capture (about {@link #MAP_BAND_NODES} nodes), starting the tile when none is under way.
     * The finished tile is queued as one MAP job. Returns 1 when it did work, 0 when there is nothing to do.
     */
    private int bandSlice(CloudSource source, SceneSnapshot.View v, GroundSnapshot ground, long gen) {
        if (band != null && bandGen != gen) {
            band = null;
        }
        if (band == null) {
            if (mapPlan.isEmpty()) {
                return 0;
            }
            MapCandidate c = mapPlan.pollFirst();
            Schedule s = schedule.get(c.key());
            if (s == null) {
                return 1;
            }
            if (s.lastMapped != NEVER && v.gameTick() >= s.lastMapped) {
                long every = c.distance() > NEAR_RANGE ? MAP_OUTER_INTERVAL : MAP_NEAR_INTERVAL;
                worstLateTicks = Math.max(worstLateTicks, v.gameTick() - s.lastMapped - every);
            }
            s.mapping = true;
            s.lastMapped = v.gameTick();
            band = new SceneSnapshot.TileColumns.Builder(source, v, c.tile(), ground == null ? GroundSnapshot.EMPTY : ground,
                    new org.realisticworldgen.client.clouds.LayerStack());
            bandGen = gen;
            bandKey = c.key();
        }
        long t0 = System.nanoTime();
        int nodes = band.advance(MAP_BAND_NODES);
        SceneSnapshot snapshot = null;
        SceneSnapshot.View sampled = band.view();
        if (band.done()) {
            snapshot = SceneSnapshot.capture(source, sampled, List.of(), List.of(band.finish()), ground, List.of());
            band = null;
        }
        long took = System.nanoTime() - t0;
        captureNodes += nodes;
        captureNanos += took;
        if (took > captureMaxNanos) {
            captureMaxNanos = took;
            captureMaxNodes = nodes;
            captureMaxTiles = 1;
        }
        if (snapshot != null) {
            captures++;
            queueMapJob(snapshot, v, gen);
        }
        return 1;
    }

    // A camera jump can strand a full queue at the old location. Keep overlapping captures in order.
    private void discardDistantCaptures() {
        if (band != null && !visibleMapTile(bandKey)) {
            cancelCapture(bandKey);
            band = null;
        }
        synchronized (lock) {
            Iterator<Job> it = maps.iterator();
            next: while (it.hasNext()) {
                Job job = it.next();
                for (SkyTileGrid.TileKey tile : job.snapshot().tiles()) {
                    if (visibleMapTile(SkyTileGrid.id(tile))) continue next;
                }
                for (SkyTileGrid.TileKey tile : job.snapshot().tiles()) cancelCapture(SkyTileGrid.id(tile));
                it.remove();
                outstandingKeys.remove(job.key());
                mapOutstanding--;
                superseded++;
            }
        }
    }

    private boolean visibleMapTile(long key) {
        Schedule s = schedule.get(key);
        return s != null && s.visibleCycle == cycles;
    }

    private void cancelCapture(long key) {
        Schedule s = schedule.get(key);
        if (s != null) {
            s.mapping = false;
            s.lastMapped = NEVER;
        }
    }

    /** Column nodes a tile's capture takes: 13 x 13 near, 4 x 4 far (the snapshot's spacing). */
    static int mapNodes(double distance) {
        int n = (int) Math.round(SkyTileGrid.TILE / SceneSnapshot.spacingFor(distance)) + 1;
        return n * n;
    }

    private void consider(Kind kind, long key, SkyTileGrid.TileKey tile, CloudCell cell, double distance, boolean live,
                          long tick, long gen, Set<Long> busy, List<Candidate> candidates, List<Long> visible) {
        visible.add(key);
        Schedule s = schedule.computeIfAbsent(key, k -> new Schedule());
        s.lastSeen = tick;
        if (busy.contains(key)) {
            return;
        }
        boolean fresh = s.lastBuilt == NEVER;
        long interval = kind == Kind.STORM ? stormInterval(distance, live) : tileInterval(distance, live);
        // WeatherSampler grows newborns from zero across a frame pair. A tiny first
        // mesh (even an empty one) would hold for 80 ticks, then reveal most of a
        // storm at once. Allow one earlier build at the standard near cadence.
        if (live && !fresh && kind == Kind.STORM && distance <= STORM_NEAR_RANGE
                && s.firstRadius > 0 && cell.r() >= 2 * s.firstRadius) {
            interval = STORM_NEAR_INTERVAL;
        }
        if (fresh || tick < s.lastBuilt || tick - s.lastBuilt >= interval) {
            candidates.add(candidate(new Job(kind, key, tile, cell, distance, fresh, tick, gen, null), s.lastBuilt,
                    interval));
        }
    }

    /**
     * A due job with its band and its order in the band: the distance, or for a rebuild minus {@link #lateness}, so the
     * most overdue relative to its interval comes first.
     */
    static Candidate candidate(Job job, long lastBuilt, long interval) {
        int band = band(job.kind(), job.fresh());
        double order = band == BAND_REBUILD ? -lateness(job.plannedTick(), lastBuilt, interval) : job.distance();
        return new Candidate(job, band, order);
    }

    /**
     * How overdue a built object is at {@code tick}, in units of its interval: {@code (tick - (lastBuilt + interval)) /
     * interval}, 0 when just due. A clock that went back (tick before lastBuilt) counts as just due; never negative,
     * never NaN.
     */
    static double lateness(long tick, long lastBuilt, long interval) {
        if (tick < lastBuilt) {
            return 0;
        }
        double late = ((double) tick - lastBuilt - interval) / Math.max(1, interval);
        return late > 0 ? late : 0;
    }

    private long[] expire(long tick) {
        List<Long> gone = new ArrayList<>();
        Iterator<Map.Entry<Long, Schedule>> it = schedule.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Schedule> e = it.next();
            Schedule s = e.getValue();
            if (s.lastSeen > tick) {
                s.lastSeen = tick;
            } else if (tick - s.lastSeen >= UNSEEN_TICKS) {
                it.remove();
                gone.add(e.getKey());
            }
        }
        long[] out = new long[gone.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = gone.get(i);
        }
        java.util.Arrays.sort(out);
        return out;
    }

    /**
     * Hands up to {@code max} finished results to {@code sink}, in completion order (render thread). Results from before
     * the last {@link #reset}, of objects forgotten since they were planned, and failed builds are dropped and counted.
     * Returns the number delivered.
     */
    public int drain(int max, Consumer<Result<R>> sink) {
        int delivered = 0;
        int budget = Math.max(0, max);
        boolean resume = false;
        while (delivered < budget) {
            Done done;
            boolean current;
            synchronized (lock) {
                done = finished.pollFirst();
                if (done == null) {
                    // Rejection leaves queued work without a pump. A paused handover may never submit another job.
                    resume = !pumpActive && (!maps.isEmpty() || !queue.isEmpty());
                    break;
                }
                current = done.job().generation() == generation;
                if (current) {
                    outstandingKeys.remove(done.job().key());
                    if (done.job().kind() == Kind.MAP) {
                        mapOutstanding = Math.max(0, mapOutstanding - 1);
                    }
                }
            }
            if (!current) {
                stale++;
                continue;
            }
            if (done.job().kind() == Kind.MAP) {
                mapDone++;
                for (SkyTileGrid.TileKey tile : done.job().snapshot().tiles()) {
                    long key = SkyTileGrid.id(tile);
                    Schedule waiting = schedule.get(key);
                    if (waiting == null) continue;
                    waiting.mapping = false;
                    // Promote only first builds still visible in this cycle. No full sky replan or extra capture budget.
                    if (!done.failed() && waiting.visibleCycle == cycles && waiting.waitingDistance >= 0
                            && mesher.tileMapped(key)) {
                        firstMeshes.addLast(new Job(Kind.TILE, key, tile, null, waiting.waitingDistance, true,
                                lastCycleTick, generation, null));
                        waiting.waitingDistance = -1;
                    }
                }
                continue;
            }
            Schedule s = schedule.get(done.job().key());
            if (s == null) {
                stale++;
                continue;
            }
            if (!s.invalidated) {
                s.lastBuilt = done.job().plannedTick();
                CloudCell cell = done.job().cell();
                s.firstRadius = !s.delivered && !done.failed() && cell != null
                        && cell.kind() >= CloudCell.KIND_SHOWER && cell.kind() <= CloudCell.KIND_COMMANDED
                        && (cell.stage() == CloudGeometry.STAGE_TOWERING || cell.stage() == CloudGeometry.STAGE_MATURE)
                        && cell.r() > 0 && cell.r() < AtmosCells.R_BIRTH / 2
                        ? cell.r() : 0;
            }
            if (done.failed()) {
                continue;
            }
            s.delivered = true;
            completed++;
            delivered++;
            @SuppressWarnings("unchecked")
            R output = (R) done.output();
            if (sink != null) {
                sink.accept(new Result<>(done.job(), output));
            }
        }
        // Submit outside the worker lock. Avoid repeated exceptions while the shared queue is still full.
        if (resume && (executor != Shared.EXECUTOR || Shared.EXECUTOR.getQueue().remainingCapacity() > 0)) {
            kick();
        }
        return delivered;
    }

    /** Every finished result. */
    public int drain(Consumer<Result<R>> sink) {
        return drain(Integer.MAX_VALUE, sink);
    }

    /**
     * Forgets everything (a level, source or style change): queued jobs are withdrawn, results still to come are dropped
     * when drained, and every tile and storm is due again as never built.
     */
    public void reset() {
        boolean idle;
        synchronized (lock) {
            generation++;
            idle = running == null;
            superseded += queue.size() + maps.size();
            queue.clear();
            maps.clear();
            mapTurn = true;
            outstandingKeys.clear();
        }
        schedule.clear();
        plan.clear();
        firstMeshes.clear();
        mapPlan.clear();
        band = null;
        synchronized (lock) {
            mapOutstanding = 0;
        }
        // An in-flight builder still owns its caches. It clears them before handing off the pump.
        if (idle) mesher.mapForget();
        lastCells = List.of();
        lastCycleTick = NEVER;
        lastView = null;
        haveSource = false;
    }

    /**
     * Marks every known tile and storm as never built, so the next cycles rebuild them all in priority order, and asks
     * for a cycle (a detail change, or a backend that lost its meshes). Results already on their way are still delivered,
     * but they do not count as the rebuild: each object stays due until a job planned after this call finishes.
     */
    public void invalidate() {
        for (Schedule s : schedule.values()) {
            s.lastBuilt = NEVER;
            s.invalidated = true;
        }
        cycleRequested = true;
    }

    /** Stops planning and withdraws queued jobs. The shared thread is not stopped: other workers may use it. */
    @Override
    public void close() {
        reset();
        closed = true;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Worker thread
    // ---------------------------------------------------------------------------------------------------------------

    private void kick() {
        synchronized (lock) {
            if (pumpActive || queue.isEmpty() && maps.isEmpty()) {
                return;
            }
            pumpActive = true;
        }
        submitPump();
    }

    private void submitPump() {
        try {
            executor.execute(this::pump);
        } catch (RejectedExecutionException e) {
            synchronized (lock) {
                pumpActive = false;
                rejectedPumps++;
                lock.notifyAll();
            }
        }
    }

    /** Runs one job, then queues itself again while jobs remain, so workers sharing the thread take turns. */
    private void pump() {
        Job job;
        synchronized (lock) {
            // MAP captures arrive nearest first. A continuous stream must neither reverse their order
            // nor starve the meshes they enable before the next cycle replaces the mesh queue.
            if (!maps.isEmpty() && (mapTurn || queue.isEmpty())) {
                job = maps.removeFirst();
                mapTurn = false;
            } else {
                job = queue.pollFirst();
                mapTurn = true;
            }
            if (job == null) {
                pumpActive = false;
                lock.notifyAll();
                return;
            }
            running = job;
        }
        Object output = null;
        boolean failed = false;
        try {
            output = mesher.build(job);
        } catch (Throwable t) {
            failed = true;
            synchronized (lock) {
                failures++;
                if (firstFailure == null) {
                    firstFailure = t;
                }
            }
            if (t instanceof VirtualMachineError error) {
                synchronized (lock) {
                    running = null;
                    finished.addLast(new Done(job, null, true));
                    pumpActive = false;
                    lock.notifyAll();
                }
                throw error;
            }
        }
        if (finishBuild(job, output, failed)) submitPump();
    }

    private boolean finishBuild(Job job, Object output, boolean failed) {
        synchronized (lock) {
            if (job.generation() == generation) return finishLocked(new Done(job, output, failed));
        }
        // Keep running set until the stale writes are gone. Neither a new build nor a second reset
        // can race the clear, and the render thread need not wait for it under the queue lock.
        mesher.mapForget();
        synchronized (lock) {
            return finishLocked(new Done(job, null, failed));
        }
    }

    private boolean finishLocked(Done result) {
        running = null;
        finished.addLast(result);
        boolean more = !queue.isEmpty() || !maps.isEmpty();
        if (!more) pumpActive = false;
        lock.notifyAll();
        return more;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Rules and counters
    // ---------------------------------------------------------------------------------------------------------------

    /** The rebuild interval in ticks of a tile whose nearest point is {@code distance} blocks away. */
    public static long tileInterval(double distance) {
        return tileInterval(distance, false);
    }

    /**
     * {@link #tileInterval(double)} for a source that may be {@link CloudSource#live() live}: near tiles every
     * {@link CloudSmoothing#LIVE_NEAR_INTERVAL} ticks and the outer ramp clipped to {@link CloudSmoothing#LIVE_OUTER_MAX_INTERVAL}.
     */
    public static long tileInterval(double distance, boolean live) {
        if (!(distance > NEAR_RANGE)) {
            return live ? CloudSmoothing.LIVE_NEAR_INTERVAL : NEAR_INTERVAL;
        }
        double f = Math.min(1, (distance - NEAR_RANGE) / (OUTER_FAR - NEAR_RANGE));
        long v = Math.round(OUTER_MIN_INTERVAL + (OUTER_MAX_INTERVAL - OUTER_MIN_INTERVAL) * f);
        return live ? Math.min(v, CloudSmoothing.LIVE_OUTER_MAX_INTERVAL) : v;
    }

    /** The rebuild interval in ticks of a storm whose centre is {@code distance} blocks away. */
    public static long stormInterval(double distance) {
        return stormInterval(distance, false);
    }

    /** {@link #stormInterval(double)} for a source that may be live: near storms normally use {@link CloudSmoothing#LIVE_NEAR_INTERVAL}. */
    public static long stormInterval(double distance, boolean live) {
        return distance > STORM_NEAR_RANGE ? STORM_FAR_INTERVAL : live ? CloudSmoothing.LIVE_NEAR_INTERVAL : STORM_NEAR_INTERVAL;
    }

    /** The {@link TileStore} key of a storm object: its cell id with the top two bits set, which no tile key has. */
    public static long stormKey(long cellId) {
        return STORM_TAG | (cellId & STORM_MASK);
    }

    /** Whether a key is a storm key. */
    public static boolean isStormKey(long key) {
        return (key & STORM_TAG) == STORM_TAG;
    }

    /** Jobs queued, running or finished and not yet drained. Never more than {@link #CAPACITY}. */
    public int outstanding() {
        synchronized (lock) {
            return queue.size() + maps.size() + (running == null ? 0 : 1) + finished.size();
        }
    }

    /** Jobs queued and not yet started. */
    public int queued() {
        synchronized (lock) {
            return queue.size() + maps.size();
        }
    }

    /** The largest {@link #outstanding} seen just after a submission. */
    public int maxOutstanding() {
        synchronized (lock) {
            return maxOutstanding;
        }
    }

    /** Builds that threw. */
    public long failures() {
        synchronized (lock) {
            return failures;
        }
    }

    /** The first exception a build threw, for the log, or null. */
    public Throwable firstFailure() {
        synchronized (lock) {
            return firstFailure;
        }
    }

    public long cycles() {
        return cycles;
    }

    /** {@link #topUp} calls that submitted something. */
    public long topUps() {
        return topUps;
    }

    /** Deferred builds and newly mapped first builds awaiting {@link #topUp}. */
    public int planned() {
        return plan.size() + firstMeshes.size();
    }

    /** Jobs submitted in all. */
    public long submitted() {
        return submitted;
    }

    /** Due objects left for a later cycle because the bound was full. */
    public long deferred() {
        return deferred;
    }

    /** Queued jobs withdrawn by a later cycle or a reset before they ran. */
    public long superseded() {
        synchronized (lock) {
            return superseded;
        }
    }

    /** Results delivered. */
    public long completed() {
        return completed;
    }

    /** Results dropped because of a reset or an expired object. */
    public long stale() {
        return stale;
    }

    /** Times the executor refused the worker's task (the render thread can resume it on drain). */
    public long rejectedPumps() {
        synchronized (lock) {
            return rejectedPumps;
        }
    }

    /** Objects the schedule knows (in range within the last {@link #UNSEEN_TICKS} ticks). */
    public int scheduled() {
        return schedule.size();
    }

    /** The tick the object was last built at (planned), or {@link Long#MIN_VALUE} when never. */
    public long lastBuilt(long key) {
        Schedule s = schedule.get(key);
        return s == null ? NEVER : s.lastBuilt;
    }

    /**
     * A pending style must receive a successful build (possibly empty) for every planned tile and storm.
     * Newly mapped tiles normally enter the plan at drain. If a mesher makes another tile ready after its
     * result was drained, allow one more cycle even if the player paused in Video Settings.
     */
    public boolean readyForHandover(long[] visible) {
        if (closed || !cycleHasSource || lastCycleTick == NEVER || visible == null) return false;
        for (long key : visible) {
            Schedule s = schedule.get(key);
            if (s == null || !s.delivered) {
                if (s != null && s.lastBuilt == NEVER && !isStormKey(key) && mesher.tileMapped(key)
                        && mapPlan.isEmpty() && band == null && planned() == 0 && outstanding() == 0) {
                    requestCycle();
                }
                return false;
            }
        }
        return true;
    }

    /** MAP jobs submitted, finished and drained; captures taken, their column nodes, total and slowest time (ms). */
    public long mapSubmitted() { return mapSubmitted; }

    public long mapDone() { return mapDone; }

    public long captures() { return captures; }

    public long captureNodes() { return captureNodes; }

    public double captureMillis() { return captureNanos / 1e6; }

    public double captureMaxMillis() { return captureMaxNanos / 1e6; }

    /** Column nodes and tiles of the slowest capture (a diagnostic for the GATE log). */
    public int captureMaxNodes() { return captureMaxNodes; }

    public int captureMaxTiles() { return captureMaxTiles; }

    /** Tiles whose target is due and not yet captured. */
    public int mapPlanned() { return mapPlan.size(); }

    /** Render-thread capture time per frame (ms), the given percentile of the last {@value #CAPTURE_FRAMES} frames that captured. */
    public double captureFrameMillis(double percentile) {
        int n = Math.min(frameCaptureCount, CAPTURE_FRAMES);
        if (n == 0) {
            return 0;
        }
        long[] copy = java.util.Arrays.copyOf(frameCaptureNanos, n);
        java.util.Arrays.sort(copy);
        return copy[Math.min(n - 1, (int) Math.ceil(percentile * n) - 1 < 0 ? 0 : (int) Math.ceil(percentile * n) - 1)] / 1e6;
    }

    /** The worst a tile's map refresh ran past its interval, in ticks (0 when always on time). */
    public long mapWorstLateTicks() { return Math.max(0, worstLateTicks); }

    /** How long the last (and the longest) run of never-mapped tiles took to clear, ms: the sky filling after a join or a teleport. */
    public double mapFillMillis() { return lastFillNanos / 1e6; }

    public double mapFillMaxMillis() { return maxFillNanos / 1e6; }

    /** Whether a key is a MAP job key. */
    public static boolean isMapKey(long key) {
        return (key & MAP_TAG) == MAP_TAG && (key & (1L << 60)) == 0;
    }

    /**
     * Waits until nothing is queued or running, up to {@code timeoutMillis}. Returns whether that happened. For tests and
     * teardown; never call it on the render thread during a frame.
     */
    boolean awaitIdle(long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMillis));
        synchronized (lock) {
            while (pumpActive || running != null || !queue.isEmpty() || !maps.isEmpty()) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return false;
                }
                TimeUnit.NANOSECONDS.timedWait(lock, left);
            }
            return true;
        }
    }
}
