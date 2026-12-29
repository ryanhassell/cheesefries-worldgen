package org.realisticworldgen.fabric.season;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.realisticworldgen.fabric.AtmosphereService;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.WeatherTickGuard;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.atmosphere.AtmosStatics;
import org.realisticworldgen.planet.season.ClimatologySeasonForcing;
import org.realisticworldgen.planet.season.FrameSeasonForcing;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonField;
import org.realisticworldgen.planet.season.SeasonFieldCodec;
import org.realisticworldgen.planet.season.SeasonForcing;
import org.realisticworldgen.planet.season.SeasonLaws;
import org.realisticworldgen.planet.season.SeasonLedgerCursor;
import org.realisticworldgen.planet.season.SeasonStepper;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * The season field's server side (SEASONS 4.1, 5.5, SN-7a): per planet level the model, the dense land index, the field and
 * its forcing, and the cursor (the end tick of the last applied slice). One worker thread steps every level; the server
 * thread only reads the weather clock's snapshot and hands the worker a plan.
 *
 * <ul>
 *   <li>{@code END_SERVER_TICK}, every 20 ticks: when the processed weather tick has passed the next 1,200-tick boundary
 *       the steps of {@link SeasonStepper#plan} are submitted to the worker; a backlog of more than a day steps in day-long
 *       slices on the climatology (so a {@code /season skip} costs seconds), then the worker publishes a copy.</li>
 *   <li>Forcing: {@link FrameSeasonForcing} on planes whose atmosphere is ready, the climatology otherwise (a cube level,
 *       the atmosphere off or failed, a coarse slice, a failed step).</li>
 *   <li>Start (3.3): a saved field that matches the model is loaded; anything else is spun up from the climatology over the
 *       32 days before the processed tick, off the server thread. A level that never becomes ready simply reports the
 *       ledger head ({@link SeasonLedgerCursor}), so it can never pin the ledger.</li>
 *   <li>Failure policy (5.5): any step failure applies the climatology for that slice, advances the cursor and logs ONCE
 *       per kind: {@code [season] step failed, climatology used: ...}.</li>
 *   <li>Save: the worker encodes the field at most every {@value #ENCODE_INTERVAL_SECONDS} s and at stop; the encoded blob
 *       is handed to {@link SeasonFieldSavedData} on the SERVER thread, together with the cursor the ledger-cursor supplier
 *       reports ({@link #ledgerCursorSupplier}): the cursor of the snapshot a save writes, never the live one.</li>
 * </ul>
 *
 * <p>The service keeps stepping while the {@code rwgSeasons} rule is false (switching it back on restores at once) and does
 * not start at all under {@code -Drwg.seasons=off}.
 */
public final class SeasonService {
    /** Real seconds between two encodes of the field on the worker. */
    public static final long ENCODE_INTERVAL_SECONDS = 120;
    /** A fine step of a catch-up that runs longer than this moves the rest of the catch-up to the climatology. */
    public static final long STEP_BUDGET_MS = 4_000;
    /** Game ticks between two looks at the clock. */
    public static final long TICK_EVERY = 20;

    /**
     * What a level publishes after every plan. The field copy stays valid for the next publish only (two buffers alternate):
     * read it on the server thread within a tick, as the window packets do (SN-7b).
     *
     * @param landCells      model cell of each land index entry
     * @param landIndexOfCell land index of each model cell, -1 for open ocean
     */
    public record Published(SeasonField field, long cursor, long seasonTick, int[] landCells, int[] landIndexOfCell) {}

    private static final Map<ResourceKey<Level>, Run> RUNS = new ConcurrentHashMap<>();
    private static volatile ExecutorService worker;

    private SeasonService() {}

    // ---------------------------------------------------------------- per-level state

    private static final class Run {
        final ServerLevel level;
        final PlanetModel model;
        final int[] landCells, landIndexOfCell;
        final SeasonFieldSavedData data;
        final SeasonLedgerCursor ledgerCursor;
        final AtomicBoolean busy = new AtomicBoolean();
        final Set<String> failureKinds = ConcurrentHashMap.newKeySet();
        boolean initSubmitted; // server thread
        long ticks; // server thread
        volatile boolean ready, dead;
        volatile long cursor = Long.MIN_VALUE;
        volatile long gameTick;
        volatile Published published;
        volatile SeasonFieldCodec.Result lastDecode;
        /** The newest encoded blob, handed to the saved data on the server thread. */
        volatile SeasonFieldSavedData.Blob pending;
        // worker-owned
        SeasonField work, backup;
        SeasonField[] buffers;
        int nextBuffer;
        ClimatologySeasonForcing.ModelClimate climate;
        long lastEncodeNanos;

        Run(ServerLevel level, PlanetModel model, int[] landCells, int[] landIndexOfCell, SeasonFieldSavedData data) {
            this.level = level;
            this.model = model;
            this.landCells = landCells;
            this.landIndexOfCell = landIndexOfCell;
            this.data = data;
            this.ledgerCursor = new SeasonLedgerCursor(() -> ledgerHead(level));
            long saved = data.cursorOfSnapshot();
            if (saved != SeasonFieldSavedData.NONE) ledgerCursor.snapshotWritten(saved);
        }
    }

    // ---------------------------------------------------------------- registration

    /** The one hub line: start, the 20-tick handler, the save hand-off and the stop. Called from {@code Seasons.register}. */
    public static void register() {
        if (!Seasons.serviceEnabled()) return;
        ServerLifecycleEvents.SERVER_STARTED.register(SeasonService::start);
        ServerTickEvents.END_SERVER_TICK.register(SeasonService::tick);
        ServerLifecycleEvents.BEFORE_SAVE.register((server, flush, force) -> drainAll());
        ServerLifecycleEvents.SERVER_STOPPING.register(SeasonService::stop);
    }

    /** True while a level has a ready field and a live worker. */
    public static boolean ready(ServerLevel level) {
        Run run = level == null ? null : RUNS.get(level.dimension());
        return run != null && run.ready && !run.dead;
    }

    /** A single server-thread lookup for decisions that cannot outlive the current level or publication. */
    static Published liveField(ServerLevel level) {
        Run run = RUNS.get(level.dimension());
        return run != null && run.level == level && run.ready && !run.dead ? run.published : null;
    }

    /** The newest published field of a level, or null before it is ready. See {@link Published} for the lifetime. */
    public static Published published(ServerLevel level) {
        Run run = level == null ? null : RUNS.get(level.dimension());
        return run == null ? null : run.published;
    }

    /**
     * The cursor supplier the ledger consumer registry reads at the start of a save (SN-19 hands it to
     * {@code PrecipitationRouterService.registerConsumer}): the cursor of the snapshot that save writes, never the live
     * stepping cursor, and the ledger head for a dead, disabled or not yet started service. Looked up on every call, so a
     * supplier taken before the level started follows the run once it exists.
     */
    public static LongSupplier ledgerCursorSupplier(ServerLevel level) {
        ResourceKey<Level> key = level.dimension();
        return () -> {
            Run run = RUNS.get(key);
            return run != null ? run.ledgerCursor.report() : ledgerHead(level);
        };
    }

    /** The end tick of the newest ledger slice, or {@link SeasonLedgerCursor#NO_LEDGER} when the level has no ledger. */
    static long ledgerHead(ServerLevel level) {
        try {
            var view = AtmosphereService.ledgerView(level);
            return view == null ? SeasonLedgerCursor.NO_LEDGER : view.ledgerTick();
        } catch (RuntimeException e) {
            return SeasonLedgerCursor.NO_LEDGER;
        }
    }

    // ---------------------------------------------------------------- lifecycle

    private static void start(MinecraftServer server) {
        RUNS.clear();
        for (ServerLevel level : server.getAllLevels()) {
            if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) continue;
            try {
                PlanetModel model = generator.model();
                int count = model.grid.count;
                int sea = model.grid.config.seaLevel();
                int[] index = new int[count];
                int lands = 0;
                for (int c = 0; c < count; c++) {
                    if (model.height(c) > sea) index[c] = lands++;
                    else index[c] = -1;
                }
                int[] cells = new int[lands];
                for (int c = 0; c < count; c++) if (index[c] >= 0) cells[index[c]] = c;
                RUNS.put(level.dimension(), new Run(level, model, cells, index, level.getDataStorage().computeIfAbsent(SeasonFieldSavedData.TYPE)));
            } catch (RuntimeException e) {
                RealisticWorldgen.LOGGER.error("[season] the season service could not start on {}; the ledger head is reported instead",
                        level.dimension().identifier(), e);
            }
        }
        if (RUNS.isEmpty()) return;
        worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "rwg-season");
            t.setDaemon(true);
            return t;
        });
    }

    private static void tick(MinecraftServer server) {
        if (RUNS.isEmpty() || worker == null) return;
        for (Run run : RUNS.values()) {
            long game = run.level.getGameTime();
            run.gameTick = game;
            if (++run.ticks % TICK_EVERY != 0) continue;
            WeatherTickGuard.run(run.level, "SeasonService", game, () -> tickLevel(run));
        }
    }

    private static void tickLevel(Run run) {
        drain(run);
        if (run.dead) return;
        Seasons.Snapshot snapshot = Seasons.snapshotOf(run.level);
        if (snapshot == null) return;
        if (!run.initSubmitted) {
            run.initSubmitted = true;
            run.busy.set(true);
            submit(run, () -> initialise(run, snapshot));
            return;
        }
        if (!run.ready) return;
        SeasonStepper.Plan plan = SeasonStepper.plan(run.cursor, snapshot.processedWeatherTick());
        if (plan.empty() || !run.busy.compareAndSet(false, true)) return;
        submit(run, () -> runPlan(run, plan, snapshot));
    }

    private static void submit(Run run, Runnable job) {
        ExecutorService w = worker;
        try {
            w.execute(() -> {
                try {
                    job.run();
                } catch (VirtualMachineError fatal) {
                    throw fatal;
                } catch (Throwable t) {
                    kill(run, t);
                } finally {
                    run.busy.set(false);
                }
            });
        } catch (RuntimeException rejected) { // the worker is shut down
            run.busy.set(false);
        }
    }

    /** A failure the stepper could not contain (a bug outside a step): the service is dead for this level and reports the head. */
    private static void kill(Run run, Throwable t) {
        run.dead = true;
        run.ready = false;
        run.ledgerCursor.markDead();
        RealisticWorldgen.LOGGER.error("[season] the season service stopped on {}; it now reports the ledger head",
                run.level.dimension().identifier(), t);
    }

    private static void stop(MinecraftServer server) {
        ExecutorService w = worker;
        worker = null;
        if (w != null) {
            w.shutdown();
            try {
                if (!w.awaitTermination(10, TimeUnit.SECONDS)) {
                    RealisticWorldgen.LOGGER.warn("[season] the worker did not finish in 10 s; the last encoded snapshot is kept");
                    w.shutdownNow();
                    for (Run run : RUNS.values()) run.ledgerCursor.markDead();
                    drainAll();
                    RUNS.clear();
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        for (Run run : RUNS.values()) {
            if (run.ready && !run.dead && run.work != null
                    && (run.pending == null || run.pending.cursor() != run.cursor)) {
                try {
                    encode(run);
                } catch (RuntimeException e) {
                    RealisticWorldgen.LOGGER.warn("[season] the final snapshot could not be encoded", e);
                }
            }
        }
        drainAll();
        for (Run run : RUNS.values()) run.ledgerCursor.markDead();
        RUNS.clear();
    }

    // ---------------------------------------------------------------- the server-thread hand-off

    private static void drainAll() {
        for (Run run : RUNS.values()) drain(run);
    }

    /** Hands the worker's newest blob to the saved data (server thread), so the data and the reported cursor change together. */
    private static void drain(Run run) {
        SeasonFieldSavedData.Blob blob = run.pending;
        if (blob == null || blob.cursor() == run.data.cursorOfSnapshot()) return;
        run.data.set(blob.bytes(), blob.cursor());
        run.ledgerCursor.snapshotWritten(blob.cursor());
    }

    // ---------------------------------------------------------------- the worker

    // The field uses slice endpoints for daylight and diurnal ripple. Put those on the
    // observed sun clock, translating back before every seasonal lookup (including the
    // cold hour). The outer stepper and FrameSeasonForcing still request weather ticks.
    static SeasonForcing climatology(SeasonField.Climate climate, Seasons.Snapshot snapshot) {
        var calendar = snapshot.calendar();
        if (snapshot.sunOffsetTicks() == 0) return new ClimatologySeasonForcing(climate, calendar::seasonTick);
        // Use the equivalent earlier solar day so a large positive cursor cannot overflow.
        long lag = SeasonLaws.DAY_TICKS - snapshot.sunOffsetTicks();
        var solar = new ClimatologySeasonForcing(climate, sun -> calendar.seasonTick(sun + lag));
        return (from, to) -> solar.slice(from - lag, to - lag);
    }

    private static void initialise(Run run, Seasons.Snapshot snapshot) {
        long t0 = System.nanoTime();
        run.climate = new ClimatologySeasonForcing.ModelClimate(run.model, run.landCells);
        run.work = new SeasonField(run.climate);
        run.backup = run.work.twin();
        run.buffers = new SeasonField[] {run.work.twin(), run.work.twin()};
        var climatology = climatology(run.climate, snapshot);
        var blob = run.data.blob();
        long fingerprint = run.model.fingerprint();
        long spin0 = System.nanoTime();
        var init = SeasonStepper.initialise(run.work, blob == null ? null : blob.bytes(), fingerprint, climatology, snapshot.processedWeatherTick());
        long spinMs = init.origin() == SeasonStepper.Origin.LOADED ? 0 : (System.nanoTime() - spin0) / 1_000_000L;
        if (!init.warning().isEmpty()) {
            RealisticWorldgen.LOGGER.warn("[season] the saved season field of {} is unusable ({}); spinning up from the climatology",
                    run.level.dimension().identifier(), init.warning());
        }
        run.cursor = init.cursor();
        publish(run, snapshot.calendar());
        encode(run);
        run.ready = true;
        run.ledgerCursor.markAlive();
        RealisticWorldgen.LOGGER.info("[season] field ready ({} cells, spin-up {} ms, forcing {}) on {} ({}, {} ms in all)",
                run.landCells.length, spinMs, AtmosphereService.hasRun(run.level) ? "FRAME" : "CLIMATOLOGY", run.level.dimension().identifier(),
                init.origin(), (System.nanoTime() - t0) / 1_000_000L);
    }

    private static void runPlan(Run run, SeasonStepper.Plan plan, Seasons.Snapshot snapshot) {
        long t0 = System.nanoTime();
        var climatology = climatology(run.climate, snapshot);
        FrameSeasonForcing frame = frameAvailable(run)
                ? new FrameSeasonForcing(climatology, run.landCells.length, frameSource(run)) : null;
        var stepper = new SeasonStepper(run.work, run.backup, frame, climatology, (kind, cause) -> failed(run, kind, cause),
                plan.cursor(), STEP_BUDGET_MS, System::nanoTime);
        int fallbacks = stepper.run(plan);
        run.cursor = stepper.cursor();
        publish(run, snapshot.calendar());
        if (System.nanoTime() - run.lastEncodeNanos >= ENCODE_INTERVAL_SECONDS * 1_000_000_000L) encode(run);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        if (plan.respin() || plan.steps().size() > 2) {
            RealisticWorldgen.LOGGER.info("[season] {} {} on {}: cursor {} in {} ms{}", plan.respin() ? "re-spun" : "caught up",
                    plan.respin() ? "the field" : plan.steps().size() + " steps", run.level.dimension().identifier(), run.cursor, ms,
                    fallbacks > 0 ? " (" + fallbacks + " on the climatology)" : "");
        }
    }

    private static void failed(Run run, String kind, Throwable cause) {
        if (run.failureKinds.add(kind + ":" + cause.getClass().getSimpleName())) {
            RealisticWorldgen.LOGGER.warn("[season] step failed, climatology used: {} ({}: {})", kind,
                    cause.getClass().getSimpleName(), cause.getMessage());
        }
    }

    private static void publish(Run run, SeasonCalendar calendar) {
        SeasonField target = run.buffers[run.nextBuffer];
        run.nextBuffer = (run.nextBuffer + 1) % run.buffers.length;
        target.copyStateFrom(run.work);
        run.published = new Published(target, run.cursor, calendar.seasonTick(run.cursor), run.landCells, run.landIndexOfCell);
    }

    private static void encode(Run run) {
        byte[] bytes = SeasonFieldCodec.encode(run.work, run.model.fingerprint(), run.cursor);
        run.lastEncodeNanos = System.nanoTime();
        run.pending = new SeasonFieldSavedData.Blob(bytes, run.cursor);
    }

    // ---------------------------------------------------------------- the frame source (worker thread)

    private static boolean frameAvailable(Run run) {
        var snapshot = AtmosphereService.snapshot(run.level);
        AtmosStatics statics = AtmosphereService.staticsOf(run.level);
        if (snapshot == null || statics == null || statics.grid().faces() != 1 || snapshot.fadesEverything()) return false;
        var health = snapshot.health();
        return health == AtmosphereService.Health.RUNNING || health == AtmosphereService.Health.CATCHING_UP
                || health == AtmosphereService.Health.PAUSED;
    }

    private static FrameSeasonForcing.FrameSource frameSource(Run run) {
        return frameSource(AtmosphereService.snapshot(run.level), AtmosphereService.staticsOf(run.level),
                run.landCells, run.gameTick);
    }

    static FrameSeasonForcing.FrameSource frameSource(AtmosphereService.AtmosphereSnapshot snapshot, AtmosStatics statics,
                                                     int[] landCells, long game) {
        return new FrameSeasonForcing.FrameSource() {
            @Override public boolean available() {
                return snapshot != null && statics != null;
            }

            @Override public FrameSeasonForcing.Sample sample(int cell, long weatherTick) {
                // After sleep the published bracket may start at dawn. Clamping older
                // slice ends to that first frame would apply its storm to the whole night.
                // A missing sample lets FrameSeasonForcing use the slice's climatology.
                if (snapshot == null || snapshot.frameA() == null || weatherTick < snapshot.frameA().tick()) return null;
                var r = SeasonFrameSampler.sample(snapshot, statics, landCells[cell], weatherTick, game);
                return r == SeasonFrameSampler.Reading.NONE ? null
                        : new FrameSeasonForcing.Sample(r.anomalyC(), r.precipMmPerTick(), r.lowCloud(), Math.hypot(r.windX(), r.windZ()));
            }
        };
    }
}
