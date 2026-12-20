package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.AtmosClimatology;
import org.realisticworldgen.planet.atmosphere.AtmosCodec;
import org.realisticworldgen.planet.atmosphere.AtmosphereReadout;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.SystemView;
import org.realisticworldgen.planet.atmosphere.VortexParams;
import org.realisticworldgen.planet.atmosphere.VortexView;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosStatics;
import org.realisticworldgen.planet.atmosphere.AtmosTopology;
import org.realisticworldgen.planet.atmosphere.AtmosphereScheduler;
import org.realisticworldgen.planet.atmosphere.AtmosphereStepper;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.LedgerSliceStore;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.atmosphere.LedgerView;
import org.realisticworldgen.planet.atmosphere.Perturbation;
import org.realisticworldgen.planet.atmosphere.Perturbations;
import org.realisticworldgen.planet.atmosphere.PrecipitationLedger;
import org.realisticworldgen.planet.atmosphere.StepInput;
import org.realisticworldgen.planet.atmosphere.StepResult;
import org.realisticworldgen.planet.atmosphere.WaterBudget;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongUnaryOperator;

/**
 * The atmosphere's shadow run on the server (ATMOSPHERE-DESIGN 3.4 to 3.9, task T25): one evolving atmosphere per planet
 * level, stepped on one background daemon thread, published as an immutable {@link AtmosphereSnapshot}, and persisted in
 * {@link AtmosphereSavedData}. Phase 1 feeds nothing: no packet, no gameplay, no hydrology and no renderer reads it. The
 * only readers are {@link #snapshot} and {@link #status} (the {@code /planet atmosphere} readout of T26).
 *
 * <p><b>Threads.</b> One daemon thread {@value #THREAD_NAME} per server, at below-normal priority, takes one action per
 * planet level in turn (round robin). LARGE and VERY_LARGE levels run their grid loops on 2 and 4 row bands
 * ({@link #bandThreads}); results do not depend on the band count (3.2). Everything the worker touches belongs to the
 * level's {@link Engine}, which no other thread changes while the worker runs; the server thread hands it the clock's
 * latest observation through a {@code volatile} field and takes back finished save payloads and operator messages through
 * atomic references.
 *
 * <p><b>Server thread, every tick</b> ({@code END_SERVER_TICK}): for every running level, {@link WeatherClockService#observe}
 * (the weather target, read as Wave 1 and T23 left it) and the level's day time are offered to the engine; every
 * {@link #SAVE_REQUEST_TICKS} game ticks a save is requested; a payload the worker finished is handed to the level's saved
 * data (which marks it dirty, so the next world save writes it); an operator message is posted; the worker is woken.
 *
 * <p><b>Start</b> ({@code SERVER_STARTED}): every non-cube planet level gets an engine (a cube level has no atmosphere
 * until phase 6: it is skipped and calm, dry and clear). Any {@code Throwable} except a {@code VirtualMachineError} fails
 * only the level that threw, or, around the whole method, every level without a run; each such level queues the join
 * line ({@link AtmosphereJoinLine}) so that every player of it is told why. The worker builds the statics off the server thread, then either restores
 * the saved payload (3.7) or, when there is none or it is refused, spins up from climatology at {@code t0 − 8 days} with
 * 480 fast steps (3.5), one step per worker turn so that a server stop interrupts it. Until the spin-up ends the published
 * frame is climatology with no precipitation: never vanilla weather, never null. {@link WeatherClockService#observe} is first
 * called here at {@code SERVER_STARTED}; weather time is conserved, so the player does not see a difference.
 *
 * <p><b>Recovery</b> (LW-24, {@link AtmosphereRecovery}): the worker iterates the live run map, which also admits a planet level
 * loaded after start ({@code ServerLevelEvents.LOAD}). A failed engine (or one paused until restart) is rebuilt at most once
 * per game hour: attempt 1 from its last saved payload, jumped to the current slice edge, later attempts from climatology; a
 * {@link VirtualMachineError} is never rebuilt by itself. The ledger of a rebuilt run is new (run epoch + 1): the ticks since
 * its last closed slice are a counted gap and no closed slice is delivered twice. {@link #restart} rebuilds at once.
 *
 * <p><b>Stop</b> ({@code SERVER_STOPPING}, before the final world save): the worker is told to stop and joined (at most
 * {@link #STOP_JOIN_MILLIS}); then the final payload of each level is encoded on the server thread from the committed
 * state and handed to the saved data, so a reload continues exactly where the run stopped.
 *
 * <p>The system property {@value #SHADOW_PROPERTY} is the emergency kill switch: with {@code -Drwg.atmosphere=off} (gradle:
 * {@code runClient -PweatherOff}) no thread starts, nothing is saved, and every planet level is calm, dry and clear.
 */
public final class AtmosphereService {
    /** System property that turns the atmosphere off on every planet level when set to {@code off}. */
    public static final String SHADOW_PROPERTY = "rwg.atmosphere";
    /** The worker thread's name. */
    public static final String THREAD_NAME = "rwg-atmosphere";
    /** Game ticks between two save requests: one ledger slice (60 s), so a world save is at most a minute behind. */
    public static final long SAVE_REQUEST_TICKS = 1_200;
    /** Longest wait for the worker to finish its current step on server stop. */
    public static final long STOP_JOIN_MILLIS = 30_000;
    /**
     * The atmosphere policy in the payload's source identity (3.7): a payload written under another policy is refused and
     * the run re-spins. Change it only with a change that makes old saved atmospheres meaningless.
     */
    public static final long ATMOS_POLICY_ID = 0x41544D4F_5031_0001L;
    /** Longest idle wait of the worker before it looks at its levels again (it is normally woken by the server tick). */
    static final long IDLE_WAIT_MILLIS = 50;
    /** Commands waiting for the worker at once; a further one is refused (P2-12). */
    static final int MAX_PENDING = 16;
    /** Ledger commands (watch, register, acknowledge) waiting for the worker at once; a further one is refused (P3-2). */
    static final int MAX_PENDING_LEDGER = 256;
    /** Watched cells waiting for the worker at once: at most the ledger's own watch bound (P3-2). */
    static final int MAX_PENDING_WATCH_CELLS = PrecipitationLedger.MAX_WATCHED;
    /** Steps the timing statistics cover (the readout's median and maximum, T26). */
    static final int TIMING_WINDOW = 100;
    /** A committed frame this far behind the target outside a known catch-up logs one warning (3.6: "over 3 steps"). */
    static final long LAG_WARN_TICKS = 3 * AtmosphereScheduler.NORMAL_SPAN;
    /** Frames kept behind the committed one: the pair before the run-ahead frame, and a fast step's span. */
    static final int KEPT_FRAMES = 4;
    /** A committed frame this far ahead of the target means the clock was reset: the run re-spins (one WARN). */
    static final long AHEAD_RESPIN_TICKS = AtmosphereScheduler.FAST_BACKLOG_TICKS;
    /**
     * A saved state this far behind the target is not caught up but re-spun (one WARN): the clock never accrues more than
     * a year in one jump, so this keeps every catch-up within the one-year (1,920 fast step) worst case of 3.4.
     */
    static final long BEHIND_RESPIN_TICKS = WeatherClock.MAX_FORWARD_ACCRUAL_TICKS;

    private AtmosphereService() {}

    // ---- what the service publishes -------------------------------------------------------------------------------

    /** The run's health, also carried as the frame's health code ({@link #code}; 0 is healthy). */
    public enum Health {
        /** Published frames are climatology while the 8-day spin-up runs (3.5). */
        SPINNING_UP(2),
        /** Normal: the pair of the current bracket is published and the worker runs ahead. */
        RUNNING(0),
        /** The committed frame is behind the bracket (after sleep, a pause or a reload); the published pair holds (3.4). */
        CATCHING_UP(1),
        /** Paused after repeated failures (3.9): the snapshot is stale since {@link AtmosphereSnapshot#staleSinceGameTick}. */
        PAUSED(3),
        /** Third pause in one game day: paused until the server restarts (3.9). */
        PAUSED_UNTIL_RESTART(4),
        /** The run could not start (statics failed to build); see the reason. */
        FAILED(5);

        public final int code;

        Health(int code) {
            this.code = code;
        }
    }

    /**
     * The water of the last complete weather day (soak criterion 2, readout of T26): raw and controller-booked deposits,
     * {@code nudgeShare = Σ|N| / Σ raw}, {@code controllerShare = Σ|controller source| / Σ delivered} and the worst
     * relative closure error of the day's steps. Shares are 0 on a day without rain.
     */
    public record DayBudget(long weatherDay, int steps, double rawDeposits, double controllerSource, double nudgeShare,
                            double controllerShare, double worstClosure) {}

    /** The newest closed ledger slice (5.1): its ticks, the model cells that received water and the totals (ledger mm). */
    public record SliceSummary(long startTick, long endTick, int wetModelCells, double liquid, double solid) {
        static SliceSummary of(LedgerSlice s) {
            double l = 0, so = 0;
            for (float v : s.liquid()) l += v;
            for (float v : s.solid()) so += v;
            return new SliceSummary(s.startTick(), s.endTick(), s.cells().length, l, so);
        }
    }

    /**
     * The controller at publication (2.10), per atmos cell: the delivered-water multiplier {@code K} (read through the
     * ledger, the only reader of {@code lnK} besides the controller) and the deficit store in years of rain
     * ({@code D / P_ann}). The arrays are this record's own; callers must not write to them.
     */
    public record Controller(AtmosTopology topology, float[] multiplier, float[] deficitYears) {
        /** The atmos cell nearest a block position (clamped to the map; WRAPPED folds), or -1 without a grid. */
        public int cellAt(double blockX, double blockZ) {
            if (topology == null || !Double.isFinite(blockX) || !Double.isFinite(blockZ)) return -1;
            int n = topology.grid().n();
            int gx = (int) Math.round(topology.gridX(blockX)), gz = (int) Math.round(topology.gridZ(blockZ));
            if (topology.wrapped()) {
                gx = Math.floorMod(gx, n);
                gz = Math.floorMod(gz, n);
            } else {
                gx = Math.clamp(gx, 0, n - 1);
                gz = Math.clamp(gz, 0, n - 1);
            }
            return topology.cellOrMinusOne(gx, gz);
        }

        public double multiplierAt(double blockX, double blockZ) {
            int i = cellAt(blockX, blockZ);
            return i < 0 || i >= multiplier.length ? 1.0 : multiplier[i];
        }

        public double deficitYearsAt(double blockX, double blockZ) {
            int i = cellAt(blockX, blockZ);
            return i < 0 || i >= deficitYears.length ? 0.0 : deficitYears[i];
        }
    }

    /**
     * What a level's atmosphere publishes (3.6): frames {@code k} and {@code k + 1} of the current bracket (or the held
     * pair during a catch-up, the climatology frame during spin-up), the health, and the live counters the readout prints.
     * Immutable; replaced by one {@code volatile} swap.
     *
     * @param reason             why the run is not healthy ("" when it is)
     * @param frameAhead         the newest committed frame (step {@code k + 2} of a healthy run: the run-ahead frame the
     *                           window packets send as soon as the worker commits it, P2-2); the held frame during spin-up
     * @param committedStep      the worker's newest committed step (frame tick {@code 100·k}, run-ahead included)
     * @param targetWeatherTick  the clock target the worker last saw
     * @param staleSinceGameTick game tick at which the snapshot went stale (a pause or a failure), or {@link Long#MIN_VALUE}
     */
    public record AtmosphereSnapshot(Health health, String reason, WeatherFrame frameA, WeatherFrame frameB,
                                     WeatherFrame frameAhead, long committedStep, long targetWeatherTick, long publishedBracketTick,
                                     long staleSinceGameTick, long steps, long rejectedSteps, long sanitisedValues,
                                     long failures, long pauses, double medianStepMs, double maxStepMs,
                                     double lastClosureError, DayBudget lastDay, SliceSummary lastSlice,
                                     Controller controller) {
        /** Weather ticks the committed frame trails the target by (0 when it runs ahead). */
        public long backlogTicks() {
            return Math.max(0, targetWeatherTick - committedStep * AtmosphereScheduler.NORMAL_SPAN);
        }

        /**
         * Whether the snapshot is stale (paused or failed, 3.9): a PAUSED sampler fades precipitation and holds wind; a
         * PAUSED_UNTIL_RESTART or FAILED one fades every field to calm ({@link #fadesEverything}).
         */
        public boolean stale() {
            return health == Health.PAUSED || health == Health.PAUSED_UNTIL_RESTART || health == Health.FAILED;
        }

        /** Whether the sampler fades every field (wind, convective and hail too), not only rain and snow (LW-23). */
        public boolean fadesEverything() {
            return health == Health.PAUSED_UNTIL_RESTART || health == Health.FAILED;
        }
    }

    /** The snapshot of a level, or null when its atmosphere is not running (see {@link #status}). Any thread. */
    public static AtmosphereSnapshot snapshot(ServerLevel level) {
        Instance in = current;
        if (in == null || level == null) return null;
        Run run = in.runs.get(level);
        return run == null ? null : run.engine.snapshot();
    }

    /** The source identity of a level's atmosphere run, or 0 when none runs. Any thread. */
    public static long sourceIdOf(ServerLevel level) {
        Instance in = current;
        if (in == null || level == null) return 0L;
        Run run = in.runs.get(level);
        return run == null ? 0L : run.engine.sourceId;
    }

    /**
     * Why a level has no snapshot, or the engine's status line when it has one ("not running: ..." reasons for the T26
     * readout). Never null, never throws.
     */
    public static String status(ServerLevel level) {
        if (!enabled()) return AtmosphereGate.OFF + " (gradlew runClient -PweatherOff)";
        Instance in = current;
        if (in == null) return "service not started";
        if (level == null) return "no level";
        Run run = in.runs.get(level);
        if (run != null) return run.engine.status();
        String skipped = in.skipped.get(level);
        return skipped != null ? skipped : "not a planet level";
    }

    /**
     * Why this level will not run an atmosphere ("skipped": cube planet, weather switched off, a start failure), or null
     * when it runs, is starting or is not a planet level. {@link AtmosphereGate} uses it to tell "starting" (empty until the
     * frames exist) from "skipped" (calm, dry and clear, with a reason). Any thread.
     */
    public static String skippedReason(ServerLevel level) {
        if (level == null) return null;
        if (!enabled()) return AtmosphereGate.OFF;
        Instance in = current;
        if (in == null || in.runs.containsKey(level)) return null;
        return in.skipped.get(level);
    }

    /** Whether the level has an atmosphere run (started, whatever its health). Any thread. */
    public static boolean hasRun(ServerLevel level) {
        Instance in = current;
        return in != null && level != null && in.runs.containsKey(level);
    }

    /**
     * The severe vortices of a snapshot within the cyclone packet reach (60 km) of {@code (x, z)}, interpolated to the run's
     * target tick, nearest first by the readout (SV-12). Empty when no vortex is alive or no frames exist. Never throws.
     */
    static List<VortexView> vortices(AtmosphereSnapshot s, double x, double z) {
        List<VortexView> out = new ArrayList<>();
        // a failed or paused-until-restart level fades every field to calm (LW-23): it names no hurricane either
        if (s == null || s.frameA() == null || s.frameB() == null || s.fadesEverything()) return out;
        try {
            WeatherSampler.vortices(s.frameA(), s.frameB(), x, z, VortexParams.PACKET_CYCLONE_REACH, s.targetWeatherTick(), out);
        } catch (RuntimeException e) {
            RealisticWorldgen.LOGGER.warn("[atmosphere] vortex readout failed", e);
            out.clear();
        }
        return out;
    }

    /** The vortices of a level around a point (see {@link #vortices(AtmosphereSnapshot, double, double)}); empty when not running. */
    public static List<VortexView> vortices(ServerLevel level, double x, double z) {
        return vortices(snapshot(level), x, z);
    }

    /**
     * The {@code /planet atmosphere} readout (T26): the run's vitals, the sample at {@code (x, y, z)}, the nearest cell and
     * system, the controller at the player's cell, the last day's water and the newest closed slice, as text lines. The
     * sample is taken at the run's target tick, with the ground from the level's motion-blocking heightmap. Read-only;
     * never throws (a failure is one line). Server thread; the snapshot it reads is immutable. The severe-vortex lines
     * (SV-12) follow the nearest system; none on a level that fades everything.
     */
    public static List<String> readout(ServerLevel level, PlanetModel model, double x, double y, double z) {
        return readout(level, model, x, y, z, true);
    }

    /**
     * {@link #readout(ServerLevel, PlanetModel, double, double, double)}; {@code withVortices} false leaves the vortex lines
     * out ({@code /weather query} prints its own, with ids: {@link AtmosphereCommands#queryLines}).
     */
    public static List<String> readout(ServerLevel level, PlanetModel model, double x, double y, double z, boolean withVortices) {
        try {
            AtmosphereSnapshot s = snapshot(level);
            if (s == null || s.frameA() == null || s.frameB() == null) return AtmosphereReadout.notRunning(status(level));
            long tick = s.targetWeatherTick();
            double ground = Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    (int) Math.floor(x), (int) Math.floor(z));
            WeatherSample sample = WeatherSampler.sample(s.frameA(), s.frameB(), x, y, z, ground, tick,
                    WeatherSampler.surfaceOf(model), null);
            List<CellView> cells = new ArrayList<>();
            WeatherSampler.cells(s.frameA(), s.frameB(), x, z, WeatherSampler.NEAREST_REACH, tick, cells);
            List<SystemView> systems = new ArrayList<>();
            List<VortexView> vortices = vortices(s, x, z);
            WeatherSampler.systems(s.frameA(), s.frameB(), x, z, WeatherSampler.NEAREST_REACH, tick, systems);
            var vitals = new AtmosphereReadout.Vitals(s.health().name(), s.reason(), s.committedStep(),
                    s.targetWeatherTick(), s.steps(), s.failures(), s.pauses(),
                    (int) Math.min(TIMING_WINDOW, s.steps()), s.medianStepMs(), s.maxStepMs());
            var controller = s.controller() == null ? null : new AtmosphereReadout.Controller(
                    s.controller().multiplierAt(x, z), s.controller().deficitYearsAt(x, z));
            var day = s.lastDay() == null ? null : new AtmosphereReadout.Day(s.lastDay().weatherDay(),
                    s.lastDay().steps(), s.lastDay().nudgeShare(), s.lastDay().controllerShare(),
                    s.lastDay().worstClosure());
            var slice = s.lastSlice() == null ? null : new AtmosphereReadout.Slice(s.lastSlice().startTick(),
                    s.lastSlice().endTick(), s.lastSlice().wetModelCells(), s.lastSlice().liquid(),
                    s.lastSlice().solid());
            double wrapSide = model.config.topology() == PlanetConfig.Topology.WRAPPED ? model.config.side() : 0;
            return AtmosphereReadout.format(vitals, controller, day, slice, sample, cells, systems, withVortices ? vortices : null,
                    x, z, wrapSide, AtmospherePackets.staleTicks(s, level.getGameTime()));
        } catch (RuntimeException e) {
            RealisticWorldgen.LOGGER.error("[atmosphere] readout failed", e);
            return List.of("atmosphere readout failed; see the server log");
        }
    }

    // ---- commands as perturbations (P2-12) ------------------------------------------------------------------------------

    /**
     * What a command asks of the atmosphere: the kind, the command point (blocks), the intensity (clamped to [0, 4] by
     * {@link Perturbations#command}), the duration in ticks (0 for the default of 12,000), the {@code here} flag and the
     * kind's extra numbers (see {@code Perturbations.command}).
     */
    public record Request(Perturbation.Kind kind, double x, double z, double intensity, long durationTicks, boolean here,
                          double... extra) {}

    /**
     * The answer to a command, built at once on the server thread.
     *
     * @param accepted     the command was queued
     * @param why          the reason when it was not
     * @param evictsOldest the cap of 16 is full, so the worker removes the oldest perturbation when this one applies
     * @param pending      commands waiting for the worker, this one included
     */
    /** A command whose cell or system the cap refused after the "forming" reply: the perturbation id and its kind (null if gone). */
    public record CellRefusal(long id, Perturbation.Kind kind) {}

    /** Server thread. The cap refusals of the level's run since the last call (LW-4); empty when there is no run. */
    public static List<CellRefusal> takeCellRefusals(ServerLevel level) {
        Engine e = engineOf(level);
        return e == null ? List.of() : e.takeCellRefusals();
    }

    public record Injected(boolean accepted, String why, boolean evictsOldest, int pending) {
        static Injected refused(String why) {
            return new Injected(false, why, false, 0);
        }
    }

    /**
     * Queues a command as a perturbation of the level's atmosphere. It is handed to the worker through an atomic queue; the
     * worker gives it an id from a counter and {@code applyStep} = the first step not yet committed, so the storm enters
     * steps after the run-ahead frame and is visible about 100 to 300 ticks later. Server thread; never throws.
     */
    public static Injected inject(ServerLevel level, Request request) {
        Engine e = engineOf(level);
        return e == null ? Injected.refused(notRunning(level)) : e.inject(request);
    }

    /** {@code /weather reset}: empties the unapplied journal and ramps every active perturbation out. Server thread. */
    public static Injected resetPerturbations(ServerLevel level) {
        Engine e = engineOf(level);
        return e == null ? Injected.refused(notRunning(level)) : e.requestReset();
    }

    // ---- the precipitation ledger for the hydrology router (P3-2) ----

    /**
     * The newest immutable ledger view the worker published, or {@code null} while the level has no run or no step has
     * committed yet. Any thread; never blocks the worker.
     */
    public static LedgerView ledgerView(ServerLevel level) {
        Engine e = engineOf(level);
        return e == null ? null : e.ledgerView();
    }

    /** The immutable statics of the level's run (any thread), or null while they are still building or there is no run. */
    public static AtmosStatics staticsOf(ServerLevel level) {
        Engine e = engineOf(level);
        return e == null ? null : e.publishedStatics();
    }

    /**
     * Asks the worker to watch model cells until {@code untilTick} (applied at its next turn; at most
     * {@value PrecipitationLedger#MAX_WATCHED} cells wait at once). False when refused (no run, the run failed, or the queue
     * is full); the router manager asks again every 100 ticks. Server thread.
     */
    public static boolean requestWatch(ServerLevel level, int[] cells, long untilTick) {
        Engine e = engineOf(level);
        return e != null && e.requestWatch(cells, untilTick);
    }

    /** Registers a slice consumer with the ledger (applied at the worker's next turn). False when refused. */
    public static boolean registerLedgerConsumer(ServerLevel level, String consumer, long cursor) {
        Engine e = engineOf(level);
        return e != null && e.registerConsumer(consumer, cursor);
    }

    /** Tells the ledger a consumer has saved its state through {@code throughTick}. False when refused. */
    public static boolean acknowledgeLedgerConsumer(ServerLevel level, String consumer, long throughTick) {
        Engine e = engineOf(level);
        return e != null && e.acknowledgeConsumer(consumer, throughTick);
    }

    private static Engine engineOf(ServerLevel level) {
        Instance in = current;
        if (in == null || level == null) return null;
        Run run = in.runs.get(level);
        return run == null ? null : run.engine;
    }

    private static String notRunning(ServerLevel level) {
        return "the atmosphere is not running here (" + status(level) + ")";
    }

    /** Whether the atmosphere is on ({@value #SHADOW_PROPERTY}; only the value {@code off} switches it off). */
    public static boolean enabled() {
        return !"off".equalsIgnoreCase(System.getProperty(SHADOW_PROPERTY, "").trim());
    }

    /** Whether {@code SERVER_STARTED} has run (a level that has no run then is not starting any more). Any thread. */
    static boolean serviceStarted() {
        return current != null;
    }

    /**
     * Runs {@code body}; any {@code Throwable} except a {@link VirtualMachineError} (out of memory, stack overflow: the JVM is
     * not trustworthy, so it propagates) is handed to {@code onFault}. Returns whether the body completed.
     */
    static boolean guarded(Runnable body, java.util.function.Consumer<Throwable> onFault) {
        try {
            body.run();
            return true;
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable t) {
            onFault.accept(t);
            return false;
        }
    }

    // ---- Fabric glue --------------------------------------------------------------------------------------------------

    /**
     * One level's run: its saved data and an engine that the worker may replace (LW-24). The run, not the engine, is what the
     * live map holds, so a rebuilt engine is found by every reader at once. {@code rebuilds} is false for a bare engine that
     * a test drives through {@link #workerLoop(BooleanSupplier, Object, List)}: it is never rebuilt on its own.
     */
    static final class Run {
        private final ServerLevel level;
        private final AtmosphereSavedData data;
        private final boolean rebuilds;
        volatile Engine engine;
        /** Set on the server thread by {@link #restart}; the worker rebuilds at its next pass. */
        volatile boolean restartRequested;
        /** What the join line says about the next retry (worker writes, server thread reads), or null. */
        volatile String retryNote;
        /** Rebuild schedule (worker only). */
        private AtmosphereRecovery.State recovery = AtmosphereRecovery.initial();
        /** Test seam: called with each rebuilt engine before its first turn; null in the game. */
        java.util.function.Consumer<Engine> onRebuilt;

        Run(ServerLevel level, AtmosphereSavedData data, Engine engine, boolean rebuilds) {
            this.level = level;
            this.data = data;
            this.engine = engine;
            this.rebuilds = rebuilds;
        }

        ServerLevel level() {
            return level;
        }

        AtmosphereSavedData data() {
            return data;
        }

        Engine engine() {
            return engine;
        }
    }

    private static final class Instance {
        final MinecraftServer server;
        // Concurrent: a planet level loaded after SERVER_STARTED is admitted on the server thread while the worker iterates.
        final Map<ServerLevel, Run> runs = new ConcurrentHashMap<>();
        final Map<ServerLevel, String> skipped = new ConcurrentHashMap<>();
        final Object signal = new Object();
        volatile boolean running = true;
        Thread thread;

        Instance(MinecraftServer server) {
            this.server = server;
        }
    }

    private static volatile Instance current;

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(AtmosphereService::start);
        ServerLevelEvents.LOAD.register(AtmosphereService::admitLoaded);
        ServerLifecycleEvents.SERVER_STOPPING.register(AtmosphereService::stop);
        ServerTickEvents.END_SERVER_TICK.register(AtmosphereService::tick);
    }

    private static void start(MinecraftServer server) {
        guarded(() -> startLevels(server), t -> {
            RealisticWorldgen.LOGGER.error("[atmosphere] start failed; every planet level without a run is calm until restart", t);
            failAll(server, t);
        });
    }

    /** The whole-start fault: levels without a run are skipped with the cause, runs without a worker fail. */
    private static void failAll(MinecraftServer server, Throwable t) {
        String reason = AtmosphereGate.failed(String.valueOf(t));
        Instance in = current != null && current.server == server ? current : new Instance(server);
        for (ServerLevel level : server.getAllLevels()) {
            if (!AtmosphereGate.planet(level)) continue;
            Run run = in.runs.get(level);
            if (run != null) run.engine().fail("start failed: " + t);
            else in.skipped.putIfAbsent(level, reason);
            AtmosphereJoinLine.queue(level, reason);
        }
        current = in;
    }

    private static void startLevels(MinecraftServer server) {
        if (current != null) stop(current.server);
        if (!enabled()) {
            RealisticWorldgen.LOGGER.info("[atmosphere] weather switched off by -D{}=off", SHADOW_PROPERTY);
            for (ServerLevel level : server.getAllLevels()) {
                if (AtmosphereGate.planet(level)) AtmosphereJoinLine.queue(level, AtmosphereGate.OFF);
            }
            return;
        }
        Instance in = new Instance(server);
        for (ServerLevel level : server.getAllLevels()) {
            if (!AtmosphereGate.planet(level)) continue;
            String name = level.dimension().identifier().toString();
            guarded(() -> startLevel(in, level, name), t -> {
                RealisticWorldgen.LOGGER.error("[atmosphere] {}: atmosphere not started", name, t);
                String reason = AtmosphereGate.failed(String.valueOf(t));
                in.skipped.put(level, reason);
                AtmosphereJoinLine.queue(level, reason);
            });
        }
        current = in;
        if (in.runs.isEmpty()) return;
        startWorker(in);
        RealisticWorldgen.LOGGER.info("[atmosphere] atmosphere started on {} level(s)", in.runs.size());
    }

    /** Starts the worker over the live run map (once; a level admitted later is picked up by its next pass). */
    private static void startWorker(Instance in) {
        if (in.thread != null) return;
        Thread t = new Thread(() -> loop(in), THREAD_NAME);
        t.setDaemon(true);
        t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2));
        in.thread = t;
        t.start();
    }

    /**
     * A planet level loaded after {@code SERVER_STARTED} gets an engine too (G25), instead of staying calm until the next
     * server start. Before the service has started the level is left to {@link #startLevels}. Server thread.
     */
    private static void admitLoaded(MinecraftServer server, ServerLevel level) {
        Instance in = current;
        if (in == null || in.server != server || !enabled() || !AtmosphereGate.planet(level)) return;
        if (in.runs.containsKey(level)) return;
        admit(in, level);
    }

    /** Builds a run for {@code level} on the live map and makes sure the worker is running; a fault is the level's alone. */
    private static void admit(Instance in, ServerLevel level) {
        String name = level.dimension().identifier().toString();
        in.skipped.remove(level);
        boolean ok = guarded(() -> startLevel(in, level, name), t -> {
            RealisticWorldgen.LOGGER.error("[atmosphere] {}: atmosphere not started", name, t);
            String reason = AtmosphereGate.failed(String.valueOf(t));
            in.skipped.put(level, reason);
            AtmosphereJoinLine.queue(level, reason);
        });
        if (ok && !in.runs.isEmpty()) startWorker(in);
    }

    /**
     * {@code /planet atmosphere restart} (operator): rebuilds the level's engine from its last saved payload at the worker's
     * next pass, whatever its health and even after a {@link VirtualMachineError}; a level that has no run is started.
     * Returns the line to tell the operator. Server thread.
     */
    public static String restart(ServerLevel level) {
        if (level == null || !AtmosphereGate.planet(level)) return "this is not a planet level";
        if (!enabled()) return AtmosphereGate.OFF;
        Instance in = current;
        if (in == null) return "the atmosphere service is not running";
        Run run = in.runs.get(level);
        if (run != null) {
            // A restart cannot revive a dead worker thread (nothing would take the request), so say so instead.
            Thread worker = in.thread;
            if (worker == null || !worker.isAlive()) return restartReply(false, run.engine.name);
            run.restartRequested = true;
            synchronized (in.signal) {
                in.signal.notifyAll();
            }
            return restartReply(true, run.engine.name);
        }
        String skipped = in.skipped.get(level);
        if (AtmosphereGate.CUBE.equals(skipped)) return skipped;
        admit(in, level);
        return in.runs.containsKey(level) ? "the atmosphere is starting on this level" : in.skipped.get(level);
    }

    /** The operator's line for {@link #restart} on a level that has a run: a rebuild is under way only when the worker lives. */
    static String restartReply(boolean workerAlive, String engineName) {
        return workerAlive ? "rebuilding the atmosphere on " + engineName + " from its last saved state"
                : "the atmosphere worker thread is not running, so " + engineName + " cannot be rebuilt; the server must be restarted";
    }

    /** What the join line says about the next rebuild of the level's engine, or null (healthy, or no run). Any thread. */
    static String retryNote(ServerLevel level) {
        Instance in = current;
        Run run = in == null || level == null ? null : in.runs.get(level);
        return run == null ? null : run.retryNote;
    }

    /**
     * Why a planet of this configuration gets no engine, or null when it gets one: only the cube planet is skipped; every
     * size of every other topology runs the atmosphere (there is no size gate).
     */
    static String startSkip(PlanetConfig config) {
        return config.topology() == PlanetConfig.Topology.CUBE ? AtmosphereGate.CUBE : null;
    }

    private static void startLevel(Instance in, ServerLevel level, String name) {
        PlanetModel model = ((PlanetChunkGenerator) level.getChunkSource().getGenerator()).model();
        String skip = startSkip(model.config);
        if (skip != null) {
            RealisticWorldgen.LOGGER.info("[atmosphere] {}: cube planet has no atmosphere until phase 6; it is calm, dry and clear",
                    name);
            in.skipped.put(level, skip);
            AtmosphereJoinLine.queue(level, skip);
            return;
        }
        var clock = WeatherClockService.observe(level);
        var data = level.getDataStorage().computeIfAbsent(AtmosphereSavedData.TYPE);
        if (!data.discarded().isEmpty()) {
            RealisticWorldgen.LOGGER.warn("[atmosphere] {}: saved atmosphere ignored ({}); spinning up", name, data.discarded());
        }
        Input first = new Input(clock.targetWeatherTick(), level.getDefaultClockTime(), clock.observation(),
                level.getGameTime(), clock.targetWeatherTick(),
                StormGameRules.naturalGenesisAllowed(level.getServer()), WeatherSpeedRules.scale(level.getServer()));
        Engine engine = new Engine(name, model, model.seed, sourceId(clock.source()), data.payload(), first);
        in.runs.put(level, new Run(level, data, engine, true));
    }

    private static void loop(Instance in) {
        workerLoop(() -> in.running, in.signal, in.runs::values);
    }

    /**
     * The worker. Every engine's turn is wrapped: a {@link Throwable} fails only that engine ({@link Engine#fail}), and a
     * {@link VirtualMachineError} (out of memory, stack overflow) also drops it from the list, so it is never stepped again
     * this session. A failure outside any turn restarts the pass over the engines that remain instead of failing them all,
     * except a {@link VirtualMachineError} there: it stops the worker and fails the levels it still ran (once, no spinning).
     * A failed level gets one operator message that names {@code logs/latest.log}. Pure Java, so the tests drive it.
     */
    static void workerLoop(BooleanSupplier running, Object signal, List<Engine> all) {
        List<Run> runs = new ArrayList<>();
        for (Engine e : all) runs.add(new Run(null, null, e, false));
        workerLoop(running, signal, () -> runs);
    }

    /**
     * The worker over a live collection of runs (the service's map, so a level admitted later is stepped too). A failed
     * engine is rebuilt by {@link #recover} at its slot; one dropped for a {@link VirtualMachineError} is never turned again
     * (only {@link #restart} replaces it).
     */
    static void workerLoop(BooleanSupplier running, Object signal, java.util.function.Supplier<? extends Collection<Run>> source) {
        Set<Engine> dropped = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Engine> announced = Collections.newSetFromMap(new IdentityHashMap<>());
        try {
            while (running.getAsBoolean()) {
                try {
                    boolean worked = false;
                    for (Run r : List.copyOf(source.get())) {
                        if (!running.getAsBoolean()) break;
                        Engine e = r.engine;
                        if (!dropped.contains(e)) {
                            try {
                                worked |= e.turn();
                            } catch (VirtualMachineError t) {
                                failEngine(e, t);
                                dropped.add(e);
                            } catch (Throwable t) {
                                failEngine(e, t);
                            }
                        }
                        worked |= recover(r);
                        announce(e, announced, r.retryNote);
                    }
                    if (!worked) {
                        synchronized (signal) {
                            if (running.getAsBoolean()) signal.wait(IDLE_WAIT_MILLIS);
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (VirtualMachineError t) {
                    throw t;
                } catch (Throwable t) {
                    RealisticWorldgen.LOGGER.error("[atmosphere] worker pass failed; it restarts over the remaining levels", t);
                }
            }
        } catch (VirtualMachineError t) {
            // Out of memory or stack overflow outside any one turn: the JVM is not trustworthy, so the pass is not retried
            // (a loop with no wait would spin). The worker stops and every level it still ran is failed with the cause once.
            for (Run r : List.copyOf(source.get())) {
                Engine e = r.engine;
                if (e.phase != Engine.Phase.FAILED) failEngine(e, t);
                recover(r);
                announce(e, announced, r.retryNote);
            }
        }
    }

    /**
     * LW-24: the rebuild of a failed engine, on the worker. The failure is seen once ({@link AtmosphereRecovery#failed}); the
     * rebuild is made when {@link AtmosphereRecovery#due} (one game hour later), or at once on {@link #restart}. A run that
     * is healthy is left alone. Attempt 1 starts from the last saved payload, later ones from climatology
     * ({@link Engine#successor}); the new engine takes the run's place and the old one is never turned again. Returns whether
     * the engine was replaced. Never throws.
     */
    static boolean recover(Run r) {
        try {
            Engine e = r.engine;
            boolean restart = r.restartRequested;
            Input seen = e.latest;
            if (seen == null || !restart && (!r.rebuilds || e.faultCause() == null)) return false;
            long now = seen.gameTick();
            if (restart) {
                r.restartRequested = false;
                r.recovery = AtmosphereRecovery.operatorRestart();
            } else {
                r.recovery = AtmosphereRecovery.failed(r.recovery, now, e.fatal);
                if (!AtmosphereRecovery.due(r.recovery, now)) {
                    r.retryNote = AtmosphereRecovery.retryText(r.recovery, now);
                    return false;
                }
            }
            AtmosphereRecovery.Source source = AtmosphereRecovery.sourceFor(r.recovery);
            Engine next = e.successor(source);
            r.recovery = AtmosphereRecovery.attempted(r.recovery);
            r.retryNote = null;
            if (r.onRebuilt != null) r.onRebuilt.accept(next);
            r.engine = next;
            RealisticWorldgen.LOGGER.warn("[atmosphere] {}: rebuilt (attempt {}) from {}; the ledger starts a new run at its first "
                    + "slice edge and the ticks since its last closed slice are a counted gap", e.name,
                    r.recovery.attempts(), source == AtmosphereRecovery.Source.SAVED_PAYLOAD ? "the last saved state" : "climatology");
            return true;
        } catch (Throwable t) {
            if (t instanceof VirtualMachineError vme) throw vme;
            RealisticWorldgen.LOGGER.error("[atmosphere] rebuild failed; the level stays as it is until the next slot", t);
            return false;
        }
    }

    /** The one operator message of a failed engine (never twice, and never an error out of a worker that is stopping). */
    private static void announce(Engine e, Set<Engine> announced, String retry) {
        try {
            if (e.phase == Engine.Phase.FAILED && announced.add(e)) {
                String message = "the atmosphere stopped on " + e.name + " (" + e.reason
                        + "); details are in logs/latest.log." + (retry == null || retry.isEmpty() ? "" : " " + retry + ".");
                if (!e.operatorMessage.compareAndSet(null, message)) announced.remove(e);
            }
        } catch (Throwable ignored) {
            announced.remove(e);
        }
    }

    private static void failEngine(Engine e, Throwable t) {
        try {
            if (t instanceof VirtualMachineError) e.fatal = true; // never rebuilt automatically (LW-24)
            e.fail("worker stopped: " + t);
            RealisticWorldgen.LOGGER.error("[atmosphere] {}: stopped after {}; the other levels keep running", e.name,
                    t instanceof VirtualMachineError ? "a virtual machine error" : "an unexpected failure", t);
        } catch (Throwable ignored) {
            // Out of memory again: the phase may already be FAILED, and the worker must go on.
        }
    }

    private static void tick(MinecraftServer server) {
        Instance in = current;
        if (in == null || in.server != server || in.runs.isEmpty()) return;
        for (Run run : in.runs.values()) {
            ServerLevel level = run.level();
            WeatherTickGuard.run(level, "AtmosphereService", level.getGameTime(), () -> offer(run));
        }
        synchronized (in.signal) {
            in.signal.notifyAll();
        }
    }

    private static void offer(Run run) {
        ServerLevel level = run.level();
        Engine engine = run.engine();
        var clock = WeatherClockService.observe(level);
        long game = level.getGameTime();
        engine.offer(clock.targetWeatherTick(), level.getDefaultClockTime(), clock.observation(), game,
                StormGameRules.naturalGenesisAllowed(level.getServer()), WeatherSpeedRules.scale(level.getServer()));
        if (Math.floorMod(game, SAVE_REQUEST_TICKS) == 0) engine.requestSaveAt(game);
        byte[] payload = engine.takePayload();
        if (payload != null) run.data().setPayload(payload);
        String message = engine.takeOperatorMessage();
        if (message != null) tellOperators(level, message);
        for (String line : AtmosphereCommands.refusalLines(engine.takeCellRefusals())) tellOperators(level, line);
        // The join line names the next retry, so it waits one tick for the worker to have scheduled it (LW-24).
        String note = run.retryNote;
        if (engine.faultCause() == null || note != null) reportFault(engine, note, reason -> AtmosphereJoinLine.queue(level, reason));
    }

    /**
     * Every fail() path (the worker thread's included) reaches the players here, on the server thread: a failed or paused
     * snapshot, and a failure before the first snapshot (no snapshot is published then, so the engine's phase decides).
     */
    static void reportFault(Engine engine, java.util.function.Consumer<String> queue) {
        reportFault(engine, null, queue);
    }

    /** As above, with the sentence about the next retry ({@link AtmosphereRecovery#retryText}) that the join line names. */
    static void reportFault(Engine engine, String retry, java.util.function.Consumer<String> queue) {
        String cause = engine.faultCause();
        if (cause != null) queue.accept(AtmosphereGate.failed(cause, retry));
    }

    /** The cause of a failure of the level's run before its first snapshot, or null. Any thread. */
    static String preSnapshotFailure(ServerLevel level) {
        Engine e = engineOf(level);
        return e == null || e.snapshot() != null ? null : e.faultCause();
    }

    static void tellOperators(ServerLevel level, String message) {
        try {
            var line = Component.literal("Realistic weather: " + message);
            var operator = Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS);
            for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
                if (operator.test(player.createCommandSourceStack())) player.sendSystemMessage(line);
            }
        } catch (RuntimeException e) {
            RealisticWorldgen.LOGGER.error("[atmosphere] could not tell operators: {}", message, e);
        }
    }

    private static void stop(MinecraftServer server) {
        Instance in = current;
        if (in == null || in.server != server) return;
        current = null;
        in.running = false;
        synchronized (in.signal) {
            in.signal.notifyAll();
        }
        boolean joined = true;
        if (in.thread != null) {
            try {
                in.thread.join(STOP_JOIN_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            joined = !in.thread.isAlive();
        }
        if (!joined) {
            RealisticWorldgen.LOGGER.warn("[atmosphere] worker did not stop within {} ms; the last periodic payload is saved",
                    STOP_JOIN_MILLIS);
        }
        for (Run run : in.runs.values()) {
            try {
                byte[] payload = joined ? run.engine().encodeFinal() : run.engine().takePayload();
                if (payload == null && joined) payload = run.engine().takePayload();
                if (payload != null) run.data().setPayload(payload);
            } catch (RuntimeException e) {
                RealisticWorldgen.LOGGER.error("[atmosphere] {}: final save failed", run.engine().name, e);
            }
        }
    }

    /**
     * Identity salt of {@link #sourceId}: the payload schema the identity was introduced with. It is NOT the live
     * {@link AtmosCodec#SCHEMA} and must never change, or every saved payload would be refused as a source mismatch and
     * re-spun (a schema-1 payload must keep decoding under a newer codec schema).
     */
    static final long SOURCE_SCHEMA_SALT = 1L;

    /**
     * The payload's source identity (3.7): world, dimension, model fingerprint and generation (the clock's source) and
     * {@link #ATMOS_POLICY_ID}.
     */
    static long sourceId(WeatherClock.Source s) {
        long h = Noise.mix(ATMOS_POLICY_ID ^ SOURCE_SCHEMA_SALT);
        h = Noise.mix(h ^ s.worldInstanceId());
        h = Noise.mix(h ^ s.dimensionInstanceId());
        h = Noise.mix(h ^ s.modelFingerprint());
        h = Noise.mix(h ^ s.modelGeneration());
        return h;
    }

    /** Row bands for a grid (7.1): 4 on VERY_LARGE (262,144 cells), 2 on LARGE (65,536), 1 otherwise; never all cores. */
    static int bandThreads(AtmosGrid grid) {
        int cells = grid.count();
        int want = cells >= 262_144 ? 4 : cells >= 65_536 ? 2 : 1;
        return Math.max(1, Math.min(want, Runtime.getRuntime().availableProcessors() - 1));
    }

    // ---- the engine: one level's run, no Minecraft --------------------------------------------------------------------

    /**
     * One observation of the server clocks, as the scheduler reads it (3.4). {@code catchUpUntil} is the highest target
     * seen at a forward jump or at the start, below which a lag is an expected catch-up and is not warned about.
     */
    record Input(long targetWeatherTick, long observedDayTime, WeatherClock.Observation observation, long gameTick,
                 long catchUpUntil, boolean naturalGenesis, double motionScale) {
        Input(long targetWeatherTick, long observedDayTime, WeatherClock.Observation observation, long gameTick,
              long catchUpUntil) {
            this(targetWeatherTick, observedDayTime, observation, gameTick, catchUpUntil, false,
                    org.realisticworldgen.planet.atmosphere.AtmosMotion.UNSCALED);
        }

        // Saved steps carry the commands and their original timing. Rules belong to the live world.
        StepInput restoreRules(StepInput saved) {
            return new StepInput(saved.step(), saved.span(), saved.sunTick(), saved.newPerturbations(),
                    naturalGenesis, motionScale);
        }

        AtmosphereScheduler.Input scheduler() {
            return new AtmosphereScheduler.Input(targetWeatherTick, observedDayTime, observation, gameTick);
        }
    }

    /**
     * How a rebuilt engine continues its predecessor's ledger (LW-24): {@code runEpoch} is the predecessor's plus one (so the
     * consumers' {@link org.realisticworldgen.planet.atmosphere.LedgerGapTracker} reports a RUN_EPOCH gap) and
     * {@code priorClosedThrough} is the end of the last slice the predecessor closed and published, so the gap runs from there
     * to the first slice edge of the new run and no closed slice is delivered twice. {@code fromSaved} is attempt 1: the
     * engine restores the saved payload and is jumped to the current weather tick (no catch-up through the dry window).
     */
    record Rebuild(long runEpoch, long priorClosedThrough, boolean fromSaved) {}

    /**
     * One level's atmosphere: the stepper, the committed state, the scheduler, the frames and the snapshot. Pure Java (no
     * Minecraft), so the tests drive it directly. The worker owns it: {@link #turn} and the private state are only touched
     * by one thread at a time (the worker, or the server thread after the worker has been joined); {@link #offer},
     * {@link #requestSave}, {@link #takePayload}, {@link #takeOperatorMessage}, {@link #snapshot} and {@link #status} are
     * safe from any thread.
     */
    static final class Engine {
        enum Phase { BUILD, SPIN_UP, RUN, FAILED }

        final String name;
        private final PlanetModel model;
        private final long seed;
        private final long sourceId;
        private final int requestedThreads;

        // Cross-thread hand-offs.
        // Publish the clock and its live rules together, including on the first turn of a replacement engine.
        private volatile Input latest;
        private volatile boolean saveRequested;
        /** The game tick of the last periodic save request (server thread only). */
        private long lastSaveRequestGameTick = Long.MIN_VALUE;
        private final AtomicReference<byte[]> payloadOut = new AtomicReference<>();
        private final AtomicReference<String> operatorMessage = new AtomicReference<>();
        /** Cells the cap refused for a command, queued by the worker for the server thread (LW-4). */
        private final java.util.concurrent.ConcurrentLinkedQueue<CellRefusal> cellRefusals =
                new java.util.concurrent.ConcurrentLinkedQueue<>();
        private volatile AtmosphereSnapshot snapshot;
        private volatile String status = "building statics";

        // Worker-owned.
        private volatile Phase phase = Phase.BUILD;
        private byte[] savedPayload;
        private AtmosphereStepper stepper;
        private AtmosStatics statics;
        private AtmosGrid grid;
        private AtmosState state;
        private AtmosphereScheduler.State sched;
        private StepInput savedNext;
        private StepInput retryInput;
        private final List<Perturbation> journal = new ArrayList<>();
        /** Commands from the server thread, drained by the worker (P2-12). */
        private final ConcurrentLinkedQueue<Command> commands = new ConcurrentLinkedQueue<>();
        private final AtomicInteger pendingCommands = new AtomicInteger();
        private final AtomicLong idCounter = new AtomicLong();
        /** Ledger commands from the server thread, drained by the worker at its next turn (P3-2). */
        private final ConcurrentLinkedQueue<LedgerCommand> ledgerCommands = new ConcurrentLinkedQueue<>();
        private final AtomicInteger pendingLedgerCommands = new AtomicInteger();
        private final AtomicInteger pendingWatchCells = new AtomicInteger();
        private final AtomicLong refusedLedgerCommands = new AtomicLong();
        /** The newest committed ledger view, replaced by one volatile swap after each commit (P3-2). */
        private volatile LedgerView ledgerView;
        /** The statics the worker built, published once for the server-thread snow forcing (P3-6w); null until then. */
        private volatile AtmosStatics publishedStatics;
        /**
         * Fresh ledgers started since the first (worker only); a change tells consumers the earlier run is gone. Monotonic
         * across engine replacement (LW-24): a rebuilt engine starts at its predecessor's epoch plus one.
         */
        private long runEpoch;
        private long priorClosedThrough = Long.MIN_VALUE;
        /** Set by the worker when the failure was a {@link VirtualMachineError}: no automatic rebuild (LW-24). */
        volatile boolean fatal;
        /** What this engine was rebuilt from ({@link #successor}), or null for a first start (LW-24). */
        private final Rebuild rebuild;
        /** The payload the engine was built from, and the newest one it encoded: what attempt 1 of a rebuild restores. */
        private final byte[] initialPayload;
        private volatile byte[] lastPayload;
        private boolean restoredFromPayload;
        /** A rebuilt engine has not yet replaced its ledger with the empty one of its new run. */
        private boolean rebuiltLedgerDue;
        private long ledgerGaps;
        /** Perturbations held by the committed state, published by the worker after each commit. */
        private volatile int activeCount;
        private final TreeMap<Long, WeatherFrame> frames = new TreeMap<>();
        private WeatherFrame publishedA, publishedB;
        private Controller controller;
        private long publishedBracket = AtmosphereScheduler.NO_TICK;
        private long staleSince = Long.MIN_VALUE;
        private Health health = Health.SPINNING_UP;
        private String reason = "spinning up";
        private long steps, sanitised, rejected;
        private double lastClosure;
        private final double[] timing = new double[TIMING_WINDOW];
        private int timingCount, timingNext;
        private DayBudget lastDay;
        private long dayIndex = Long.MIN_VALUE;
        private int daySteps;
        private double dayRaw, dayCtrl, dayCtrlAbs, dayNudgeAbs, dayWorst;
        private SliceSummary lastSlice;
        private boolean lagWarned, encodeWarned;
        /** A lag below this target is a catch-up after a pause, not a slow worker. */
        private long quietUntil = Long.MIN_VALUE;
        // Spin-up (3.5).
        private long t0, day0;
        private AtmosState spinState;
        private AtmosDiagnostics spinDiag;
        private int spinDone, spinRejected;
        private long spinStartNanos;

        Engine(String name, PlanetModel model, long seed, long sourceId, byte[] payload, Input first) {
            this(name, model, seed, sourceId, payload, first, -1);
        }

        /** @param threads row bands, or a negative value for {@link #bandThreads} */
        Engine(String name, PlanetModel model, long seed, long sourceId, byte[] payload, Input first, int threads) {
            this(name, model, seed, sourceId, payload, first, threads, null);
        }

        Engine(String name, PlanetModel model, long seed, long sourceId, byte[] payload, Input first, int threads,
               Rebuild rebuild) {
            this.rebuild = rebuild;
            this.initialPayload = payload;
            this.rebuiltLedgerDue = rebuild != null;
            if (rebuild != null) {
                this.runEpoch = rebuild.runEpoch();
                this.priorClosedThrough = rebuild.priorClosedThrough();
            }
            this.name = name;
            this.model = model;
            this.seed = seed;
            this.sourceId = sourceId;
            this.savedPayload = payload;
            this.latest = first;
            this.requestedThreads = threads;
        }

        // ---- any thread ----

        /** The server thread's newest observation; a forward jump raises the catch-up mark (no lag warning below it). */
        void offer(long target, long dayTime, WeatherClock.Observation observation, long gameTick,
                   boolean naturalGenesis, double motionScale) {
            Input prev = latest;
            long mark = prev == null ? target : prev.catchUpUntil();
            if (observation == WeatherClock.Observation.JUMPED) mark = Math.max(mark, target);
            latest = new Input(target, dayTime, observation, gameTick, mark, naturalGenesis, motionScale);
        }

        // Standalone engine drivers offer a clock without a server or game rules.
        void offer(long target, long dayTime, WeatherClock.Observation observation, long gameTick) {
            Input in = latest;
            offer(target, dayTime, observation, gameTick, in.naturalGenesis(), in.motionScale());
        }

        void setMotionScale(double scale) {
            Input in = latest;
            latest = new Input(in.targetWeatherTick(), in.observedDayTime(), in.observation(), in.gameTick(),
                    in.catchUpUntil(), in.naturalGenesis(), scale);
        }

        void setNaturalGenesis(boolean allowed) {
            Input in = latest;
            latest = new Input(in.targetWeatherTick(), in.observedDayTime(), in.observation(), in.gameTick(),
                    in.catchUpUntil(), allowed, in.motionScale());
        }

        boolean naturalGenesis() {
            return latest.naturalGenesis();
        }

        void requestSave() {
            saveRequested = true;
        }

        /**
         * The periodic save request of the server tick: at most once per game tick, so a game time held still on a
         * multiple of the save period ({@code /tick freeze}) does not re-encode the payload every tick. Server thread only.
         */
        boolean requestSaveAt(long gameTick) {
            if (gameTick == lastSaveRequestGameTick) return false;
            lastSaveRequestGameTick = gameTick;
            requestSave();
            return true;
        }

        byte[] takePayload() {
            return payloadOut.getAndSet(null);
        }

        /** Server thread. The cells refused at the cap since the last call, oldest first (each is one follow-up line). */
        List<CellRefusal> takeCellRefusals() {
            List<CellRefusal> out = new ArrayList<>();
            CellRefusal c;
            while ((c = cellRefusals.poll()) != null) out.add(c);
            return out;
        }

        /** Worker. Queues one entry per object the cell or system cap refused in a committed step. */
        private void noteRefusals(AtmosDiagnostics d) {
            Perturbations.Report pr = d == null ? null : d.perturbations;
            if (pr == null || pr.refusedIds.isEmpty() || state == null) return;
            for (long id : pr.refusedIds) {
                Perturbation.Kind kind = null;
                for (Perturbation p : state.perturbations) if (p.id == id) kind = p.kind;
                if (cellRefusals.size() < Perturbations.CAP) cellRefusals.add(new CellRefusal(id, kind));
            }
        }

        String takeOperatorMessage() {
            return operatorMessage.getAndSet(null);
        }

        AtmosphereSnapshot snapshot() {
            return snapshot;
        }

        String status() {
            return status;
        }

        Phase phase() {
            return phase;
        }

        /** Test access: the ledger epoch of this engine's run (worker or joined thread only). */
        long runEpoch() {
            return runEpoch;
        }

        /** Test access: whether the engine restored a payload (false: it spun up from climatology). */
        boolean restoredFromPayload() {
            return restoredFromPayload;
        }

        /**
         * LW-24, worker. The engine that replaces this one after a failure (or an operator restart): the same level, model
         * and identity and the newest clock observation; attempt 1 ({@code SAVED_PAYLOAD}) is given the newest payload this
         * engine encoded (else the one it was built from), later attempts none, so they spin up from climatology. Its ledger
         * epoch is this one's plus one, and the gap starts at the last slice this engine published as closed.
         */
        Engine successor(AtmosphereRecovery.Source source) {
            boolean saved = source == AtmosphereRecovery.Source.SAVED_PAYLOAD;
            byte[] payload = !saved ? null : lastPayload != null ? lastPayload : initialPayload;
            LedgerView seen = ledgerView;
            long closed = seen == null ? priorClosedThrough : seen.closedThrough();
            return new Engine(name, model, seed, sourceId, payload, latest, requestedThreads,
                    new Rebuild(runEpoch + 1, closed, saved));
        }

        // ---- commands (P2-12) ----

        /** A queued command: an addition, or a reset. */
        private record Command(Request request, boolean reset, long arrivalTick) {}

        /** Server thread. Queues the request (at most {@link #MAX_PENDING} wait at once); refused when the run failed. */
        Injected inject(Request request) {
            if (phase == Phase.FAILED) return Injected.refused("the atmosphere failed (" + status + ")");
            if (request == null || request.kind() == null) return Injected.refused("no command");
            int waiting = pendingCommands.incrementAndGet();
            if (waiting > MAX_PENDING) {
                pendingCommands.decrementAndGet();
                return Injected.refused(MAX_PENDING + " commands are already waiting for the atmosphere; try again in a moment");
            }
            commands.add(new Command(request, false, latest.targetWeatherTick()));
            return new Injected(true, "", activeCount + waiting > Perturbations.CAP, waiting);
        }

        /** Server thread. Queues a reset. */
        Injected requestReset() {
            if (phase == Phase.FAILED) return Injected.refused("the atmosphere failed (" + status + ")");
            commands.add(new Command(null, true, latest.targetWeatherTick()));
            return new Injected(true, "", false, pendingCommands.get());
        }

        // A reset cancels unapplied commands even if the next input already copied them.
        // Preserve the step's timing, sun and rules, including on a rejected step awaiting retry.
        private static StepInput withoutCommands(StepInput input) {
            if (input == null || input.newPerturbations().isEmpty()) return input;
            return new StepInput(input.step(), input.span(), input.sunTick(), List.of(),
                    input.naturalGenesis(), input.motionScale());
        }

        /**
         * Drain in arrival order. A command waits for both the end of any fixed input and the
         * run-ahead frame for its arrival tick. Otherwise catch-up can exhaust its duration
         * before players see it. A reset starts fading active weather at the first open step.
         */
        private boolean drainCommands() {
            if (commands.isEmpty() || state == null) return false;
            long open = state.step;
            StepInput fixed = retryInput != null ? retryInput : savedNext;
            if (fixed != null && fixed.step() == open) {
                open += Math.ceilDiv(fixed.span(), AtmosState.STEP_TICKS);
            }
            Command c;
            boolean any = false;
            while ((c = commands.poll()) != null) {
                any = true;
                if (c.reset()) {
                    journal.removeIf(p -> p.applyStep >= state.step);
                    savedNext = withoutCommands(savedNext);
                    retryInput = withoutCommands(retryInput);
                    long end = open + Perturbation.RAMP_TICKS / AtmosState.STEP_TICKS;
                    for (Perturbation p : state.perturbations) {
                        if (p.endStep > end) p.endStep = Math.max(end, p.applyStep);
                    }
                    continue;
                }
                pendingCommands.decrementAndGet();
                Request r = c.request();
                long apply = AtmosphereScheduler.journalApplyStep(open, c.arrivalTick());
                long weatherNow = c.arrivalTick();
                long id = idCounter.updateAndGet(v -> Math.max(v + 1, weatherNow));
                journal.add(Perturbations.command(r.kind(), id, apply, r.x(), r.z(), r.intensity(), r.durationTicks(), r.here(),
                        r.extra()));
                while (journal.size() > Perturbations.CAP) journal.remove(0);
            }
            return any;
        }

        // ---- ledger commands (P3-2) ----

        private enum LedgerOp { WATCH, REGISTER, ACKNOWLEDGE }

        private record LedgerCommand(LedgerOp op, String consumer, long tick, int[] cells) {}

        /** The newest ledger view, or null before the first committed step. */
        LedgerView ledgerView() {
            return ledgerView;
        }

        AtmosStatics publishedStatics() {
            return publishedStatics;
        }

        /** Server thread. Queues a watch; refused when the run failed or too much already waits. Never blocks. */
        boolean requestWatch(int[] cells, long untilTick) {
            if (phase == Phase.FAILED || cells == null || cells.length == 0) return false;
            int n = Math.min(cells.length, MAX_PENDING_WATCH_CELLS);
            if (pendingWatchCells.addAndGet(n) > MAX_PENDING_WATCH_CELLS || !reserveLedgerSlot()) {
                pendingWatchCells.addAndGet(-n);
                refusedLedgerCommands.incrementAndGet();
                return false;
            }
            ledgerCommands.add(new LedgerCommand(LedgerOp.WATCH, null, untilTick, Arrays.copyOf(cells, n)));
            return true;
        }

        boolean registerConsumer(String consumer, long cursor) {
            return queueLedger(new LedgerCommand(LedgerOp.REGISTER, consumer, cursor, null));
        }

        boolean acknowledgeConsumer(String consumer, long throughTick) {
            return queueLedger(new LedgerCommand(LedgerOp.ACKNOWLEDGE, consumer, throughTick, null));
        }

        private boolean queueLedger(LedgerCommand c) {
            if (phase == Phase.FAILED || c.consumer() == null || !reserveLedgerSlot()) {
                if (phase != Phase.FAILED) refusedLedgerCommands.incrementAndGet();
                return false;
            }
            ledgerCommands.add(c);
            return true;
        }

        private boolean reserveLedgerSlot() {
            if (pendingLedgerCommands.incrementAndGet() > MAX_PENDING_LEDGER) {
                pendingLedgerCommands.decrementAndGet();
                return false;
            }
            return true;
        }

        /**
         * Worker. Applies the queued watch, register and acknowledge commands to the ledger in arrival order, at the start
         * of a turn and so before the next step. Nothing here waits for a consumer: the commands only change the ledger's
         * own bookkeeping. They stay queued while the ledger does not exist yet. True if any was applied.
         */
        private boolean drainLedgerCommands() {
            PrecipitationLedger ledger = stepper == null ? null : stepper.ledger();
            if (ledger == null || ledgerCommands.isEmpty()) return false;
            LedgerCommand c;
            boolean any = false;
            while ((c = ledgerCommands.poll()) != null) {
                any = true;
                pendingLedgerCommands.decrementAndGet();
                switch (c.op()) {
                    case WATCH -> {
                        pendingWatchCells.addAndGet(-c.cells().length);
                        ledger.watch(c.cells(), c.tick());
                    }
                    case REGISTER -> ledger.register(c.consumer(), c.tick());
                    case ACKNOWLEDGE -> ledger.acknowledge(c.consumer(), c.tick());
                }
            }
            return any;
        }

        /**
         * Worker. Publishes the ledger as an immutable view by one volatile swap (P3-2). Idempotent per commit; turns the
         * store's compaction on the first time (the plain store keeps every slice until acknowledged).
         */
        private void publishLedgerView() {
            PrecipitationLedger ledger = stepper == null ? null : stepper.ledger();
            if (ledger == null) return;
            if (!ledger.store().compactionEnabled()) ledger.store().setCompactionAt(LedgerSliceStore.COMPACT_AT);
            ledgerView = ledger.view(runEpoch, priorClosedThrough);
        }

        /** Test access: ledger commands refused since the engine was built. */
        long refusedLedgerCommands() {
            return refusedLedgerCommands.get();
        }

        /** Test access: gaps declared by failed steps since the engine was built. */
        long ledgerGaps() {
            return ledgerGaps;
        }

        /** Test access: the worker's own ledger (worker or joined thread only). */
        PrecipitationLedger workerLedger() {
            return stepper == null ? null : stepper.ledger();
        }

        /** Test access: the journal as "id@applyStep". */
        List<String> journalView() {
            List<String> out = new ArrayList<>();
            for (Perturbation p : journal) out.add(p.id + "@" + p.applyStep);
            return out;
        }

        // ---- worker ----

        /** One action (build, one spin-up step, or one scheduler decision) plus a requested save. True if it did work. */
        boolean turn() {
            Input in = latest;
            boolean worked;
            try {
                Runnable probe = turnProbe;
                if (probe != null) probe.run();
                boolean drained = phase == Phase.RUN && (drainLedgerCommands() | drainCommands());
                worked = drained | switch (phase) {
                    case BUILD -> build(in);
                    case SPIN_UP -> spinStep();
                    case RUN -> runTurn(in);
                    case FAILED -> false;
                };
            } catch (RuntimeException e) {
                // Only a caller bug reaches here (the stepper and the scheduler never throw on a value).
                fail("unexpected failure: " + e);
                RealisticWorldgen.LOGGER.error("[atmosphere] {}: stopped after an unexpected failure", name, e);
                return false;
            }
            if (saveRequested && phase == Phase.RUN) {
                saveRequested = false;
                byte[] p = encode(latest);
                if (p != null) {
                    lastPayload = p;
                    payloadOut.set(p);
                }
                worked = true;
            }
            return worked;
        }

        /** The final payload after the worker has stopped (server thread). Null while no state is committed. */
        byte[] encodeFinal() {
            if (phase != Phase.RUN) return null;
            // The worker has joined. Include accepted changes even if its last turn
            // ended before the server submitted them.
            drainLedgerCommands();
            drainCommands();
            return encode(latest);
        }

        /**
         * The cause the players are told about, or null when the run has none. The snapshot's own health decides once there
         * is a snapshot; before the first snapshot (statics failed, or an error in the first turn) {@link #fail} publishes
         * nothing, so the engine's own FAILED phase is the only signal (LW-2b). Any thread.
         */
        String faultCause() {
            AtmosphereSnapshot s = snapshot;
            if (s != null) {
                return s.health() == Health.FAILED || s.health() == Health.PAUSED_UNTIL_RESTART ? s.reason() : null;
            }
            return phase == Phase.FAILED ? reason : null;
        }

        void fail(String why) {
            // The plain fields come first and the volatile phase last, so a reader that sees FAILED sees the reason.
            health = Health.FAILED;
            reason = why;
            status = "failed: " + why;
            phase = Phase.FAILED;
            AtmosphereSnapshot s = snapshot;
            // The fail tick is the newest game tick the server thread offered (a pause that came first keeps its earlier tick,
            // so the sky does not snap back before it fades); the snapshot then fades to calm over STALE_FADE_TICKS (LW-23).
            Input seen = latest;
            if (staleSince == Long.MIN_VALUE && seen != null) staleSince = seen.gameTick();
            if (s != null) snapshot = withHealth(s, Health.FAILED, why, staleSince != Long.MIN_VALUE ? staleSince : s.staleSinceGameTick());
        }

        private boolean build(Input in) {
            long started = System.nanoTime();
            try {
                AtmosGrid g = AtmosGrid.of(model.config);
                int threads = requestedThreads > 0 ? requestedThreads : bandThreads(g);
                stepper = AtmosphereStepper.of(model, seed, threads);
                statics = stepper.statics();
                publishedStatics = statics;
                grid = statics.grid();
            } catch (RuntimeException e) {
                fail("statics failed: " + e);
                RealisticWorldgen.LOGGER.error("[atmosphere] {}: statics failed; the shadow atmosphere is off for this level",
                        name, e);
                return true;
            }
            RealisticWorldgen.LOGGER.info("[atmosphere] {}: statics built in {} ms ({} atmos cells)", name,
                    (System.nanoTime() - started) / 1_000_000, grid.count());
            byte[] payload = savedPayload;
            savedPayload = null;
            if (payload != null && restore(payload, in)) return true;
            startSpinUp(in);
            return true;
        }

        /** Restores a saved run (3.7). On any refusal: one WARN, nothing kept, and the caller spins up. */
        boolean restore(byte[] payload, Input in) {
            AtmosCodec.DecodeResult r = AtmosCodec.decode(payload, sourceId);
            if (!r.ok()) {
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: saved atmosphere refused ({}: {}); spinning up from climatology",
                        name, r.reason(), r.detail());
                return false;
            }
            AtmosCodec.Parts p = r.parts();
            AtmosState s = p.state();
            if (s == null || s.count() != grid.count()) {
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: saved atmosphere is laid over another grid; spinning up", name);
                return false;
            }
            long frameTick = s.step * AtmosphereScheduler.NORMAL_SPAN;
            if (frameTick - in.targetWeatherTick() > AHEAD_RESPIN_TICKS || s.step < 0) {
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: saved atmosphere at tick {} is ahead of the weather clock ({}); "
                        + "spinning up", name, frameTick, in.targetWeatherTick());
                return false;
            }
            if (in.targetWeatherTick() - frameTick > BEHIND_RESPIN_TICKS) {
                // A run left off (the shadow switch, or a pause until restart) while play went on: catching up the whole
                // gap would break the one-year bound of 3.4, so a spin-up (480 fast steps) replaces it.
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: saved atmosphere at tick {} is more than a year behind the "
                        + "weather clock ({}); spinning up", name, frameTick, in.targetWeatherTick());
                return false;
            }
            PrecipitationLedger ledger = PrecipitationLedger.of(statics, model, frameTick);
            String why = p.restoreLedger(ledger);
            if (why != null) {
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: saved precipitation ledger refused ({}); spinning up", name, why);
                return false;
            }
            boolean jumped = false;
            if (rebuiltLedgerDue) {
                // LW-24, attempt 1 of a rebuild: the state is jumped to the slice edge at or before the weather clock, with no
                // catch-up through the dry window (its fields stay as saved), and the ledger is a NEW run that starts on
                // that edge, empty: [last closed slice, edge) is the counted gap, nothing already closed is re-emitted. The
                // registrations the saved ledger holds carry over; later ones re-register (they are not assumed to survive).
                long edge = Math.floorDiv(in.targetWeatherTick(), LedgerSliceStore.SLICE_TICKS)
                        * (LedgerSliceStore.SLICE_TICKS / AtmosState.STEP_TICKS);
                if (edge > s.step) {
                    s.step = edge;
                    frameTick = edge * AtmosState.STEP_TICKS;
                    jumped = true;
                }
                ledger = beginRebuiltLedger(frameTick, ledger.store().consumersSnapshot());
            } else {
                stepper.useLedger(ledger);
            }
            restoredFromPayload = true;
            state = s;
            journal.clear();
            if (!jumped) journal.addAll(p.journal());
            long top = 0;
            for (Perturbation q : journal) top = Math.max(top, q.id);
            for (Perturbation q : s.perturbations) top = Math.max(top, q.id);
            idCounter.set(top);
            activeCount = s.perturbations.size();
            AtmosCodec.ServiceCounters c = p.counters();
            steps = c.steps();
            sanitised = c.sanitisedValues();
            rejected = c.rejectedSteps();
            sched = new AtmosphereScheduler.State(s.step, frameTick, AtmosphereScheduler.NO_TICK, c.health()).afterRestart();
            savedNext = !jumped && p.next() != null && p.next().step() == s.step ? p.next() : null;
            frames.clear();
            frames.put(s.step, calmFrame(s, frameTick, sunNow(in, frameTick), Health.CATCHING_UP));
            phase = Phase.RUN;
            publishLedgerView();
            health = Health.CATCHING_UP;
            reason = "restored; waiting for the first stepped frame";
            status = "restored at step " + s.step;
            publishHeld(in);
            RealisticWorldgen.LOGGER.info("[atmosphere] {}: restored at step {} ({} steps so far)", name, s.step, steps);
            return true;
        }

        /**
         * LW-24. The ledger of a rebuilt run: new, empty, starting on the slice edge at or before {@code tick}, with the
         * given consumer registrations. The run epoch was set at construction, so the gap tracker reports
         * {@code [priorClosedThrough, this ledger's first slice)} as a RUN_EPOCH gap.
         */
        private PrecipitationLedger beginRebuiltLedger(long tick, Map<String, Long> consumers) {
            PrecipitationLedger fresh = PrecipitationLedger.of(statics, model, tick);
            for (Map.Entry<String, Long> e : consumers.entrySet()) fresh.register(e.getKey(), e.getValue());
            stepper.useLedger(fresh);
            rebuiltLedgerDue = false;
            return fresh;
        }

        private void startSpinUp(Input in) {
            t0 = in.targetWeatherTick();
            day0 = in.observedDayTime();
            long kEnd = Math.floorDiv(t0, (long) AtmosState.STEP_TICKS);
            long k = kEnd - AtmosphereStepper.SPIN_UP_TICKS / AtmosState.STEP_TICKS;
            LongUnaryOperator sunAt = this::spinSun;
            PrecipitationLedger earlier = stepper.ledger();
            if (earlier != null) {
                // A second spin-up (the clock moved back): a fresh ledger, so no slice spans the two runs. The run epoch
                // moves, and the router turns that into a counted gap from the earlier run's last closed tick (P3-2). The
                // consumers' registrations and the watched cells go with it, so retention keeps covering them.
                PrecipitationLedger fresh = PrecipitationLedger.of(statics, model, k * AtmosState.STEP_TICKS);
                for (Map.Entry<String, Long> e : earlier.store().consumersSnapshot().entrySet()) {
                    fresh.register(e.getKey(), e.getValue());
                }
                priorClosedThrough = earlier.store().openStartTick();
                runEpoch++;
                stepper.useLedger(fresh);
            }
            publishedA = null;
            publishedB = null;
            publishedBracket = AtmosphereScheduler.NO_TICK;
            controller = null;
            retryInput = null;
            savedNext = null;
            spinState = stepper.climatology(k * AtmosState.STEP_TICKS, sunAt.applyAsLong(k * AtmosState.STEP_TICKS));
            spinDiag = null;
            spinDone = 0;
            spinRejected = 0;
            spinStartNanos = System.nanoTime();
            phase = Phase.SPIN_UP;
            health = Health.SPINNING_UP;
            reason = "spinning up (8 days of weather before the first frame)";
            status = "spinning up";
            long tEnd = kEnd * AtmosState.STEP_TICKS;
            AtmosState clim = stepper.climatology(tEnd, spinSun(tEnd));
            WeatherFrame f = calmFrame(clim, tEnd, spinSun(tEnd), Health.SPINNING_UP);
            snapshot = new AtmosphereSnapshot(Health.SPINNING_UP, reason, f, f, f, kEnd, in.targetWeatherTick(),
                    AtmosphereScheduler.NO_TICK, Long.MIN_VALUE, steps, rejected, sanitised, 0, 0, 0, 0, 0, null, null,
                    null);
        }

        /** The spin-up's sun: the drawn sun at {@code t0}, run backwards with the weather (3.4, 3.5). */
        long spinSun(long tick) {
            return AtmosphereScheduler.sunTick(day0, t0, tick, false);
        }

        /** One fast spin-up step: the same steps as {@link AtmosphereStepper#spinUp}, one per worker turn. */
        private boolean spinStep() {
            long tick = spinState.step * AtmosState.STEP_TICKS;
            StepResult r = stepper.step(spinState, new StepInput(spinState.step, AtmosphereStepper.FAST_SPAN,
                    spinSun(tick), List.of()));
            spinDone++;
            sanitised += r.sanitized();
            if (r.rejected()) {
                spinRejected++;
                rejected++;
                long next = spinState.step + AtmosphereStepper.FAST_SPAN / AtmosState.STEP_TICKS;
                spinState = stepper.climatology(next * AtmosState.STEP_TICKS, spinSun(next * AtmosState.STEP_TICKS));
                spinDiag = null;
            } else {
                spinState = r.next();
                spinDiag = r.diag();
            }
            if (spinDone % 48 == 0) status = "spinning up (" + spinDone + " of " + AtmosphereStepper.SPIN_UP_STEPS + " steps)";
            if (spinDone >= AtmosphereStepper.SPIN_UP_STEPS) finishSpinUp();
            return true;
        }

        private void finishSpinUp() {
            state = spinState;
            long frameTick = state.step * AtmosState.STEP_TICKS;
            sched = AtmosphereScheduler.State.start(state.step, frameTick);
            frames.clear();
            // Spin-up physics is unchanged. Its first displayed velocities follow the server rule.
            if (spinDiag != null) spinDiag.motionScale = latest.motionScale();
            frames.put(state.step, spinDiag != null
                    ? frame(state, spinDiag, Health.RUNNING)
                    : calmFrame(state, frameTick, spinSun(frameTick), Health.SPINNING_UP));
            spinState = null;
            spinDiag = null;
            // LW-24: a rebuilt run does not publish the spin-up's eight days of slices, which would re-emit ticks that
            // consumers already took from the failed run; its ledger starts empty here, in the new epoch.
            if (rebuiltLedgerDue) beginRebuiltLedger(frameTick, Map.of());
            phase = Phase.RUN;
            publishLedgerView();
            health = Health.CATCHING_UP;
            reason = "";
            status = "running";
            RealisticWorldgen.LOGGER.info("[atmosphere] {}: spun up in {} ms ({} fast steps, {} rejected); first frame at tick {}",
                    name, (System.nanoTime() - spinStartNanos) / 1_000_000, spinDone, spinRejected, frameTick);
        }

        private boolean runTurn(Input in) {
            long frameTick = sched.frameTick();
            if (frameTick - in.targetWeatherTick() > AHEAD_RESPIN_TICKS) {
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: the weather clock moved back to {} while the atmosphere is at {}; "
                        + "spinning up again", name, in.targetWeatherTick(), frameTick);
                startSpinUp(in);
                return true;
            }
            AtmosphereScheduler.Decision d = AtmosphereScheduler.decide(sched, in.scheduler());
            sched = d.state();
            AtmosphereScheduler.Action a = d.action();
            switch (a.kind()) {
                case STEP:
                    return doStep(a, in);
                case PUBLISH:
                    publish(a.bracketTick(), in);
                    sched = AtmosphereScheduler.published(sched, a.bracketTick());
                    return true;
                case PAUSE:
                    if (health != Health.PAUSED && health != Health.PAUSED_UNTIL_RESTART) {
                        markPaused(a.untilGameTick(), in.gameTick(), in);
                    }
                    return false;
                case WAIT:
                default:
                    return false;
            }
        }

        private boolean doStep(AtmosphereScheduler.Action a, Input in) {
            long k = a.step();
            int span = (int) a.span();
            StepInput input;
            if (retryInput != null && retryInput.step() == k) {
                input = retryInput;
            } else if (savedNext != null && savedNext.step() == k && savedNext.span() == span) {
                input = in.restoreRules(savedNext);
            } else {
                input = new StepInput(k, span, a.sunTick(), journalFor(k, span), in.naturalGenesis(), in.motionScale());
            }
            savedNext = null;
            long started = System.nanoTime();
            StepResult r = null;
            RuntimeException error = null;
            try {
                r = stepper.step(state, input);
            } catch (RuntimeException e) {
                error = e;
            }
            double ms = (System.nanoTime() - started) / 1.0e6;
            if (r == null || r.rejected()) {
                String why = r == null ? String.valueOf(error) : stepper.lastRejection();
                boolean ledgerTouched = r == null || stepper.lastRejectionCommittedLedger();
                failed(k, input, why, error, ledgerTouched, in);
                return true;
            }
            retryInput = null;
            state = r.next();
            sched = AtmosphereScheduler.stepCommitted(sched, input.span());
            dropJournal(k, input.span());
            activeCount = state.perturbations.size();
            steps++;
            sanitised += r.sanitized();
            lastClosure = r.closureError();
            timing[timingNext] = ms;
            timingNext = (timingNext + 1) % timing.length;
            timingCount = Math.min(timing.length, timingCount + 1);
            book(k, r);
            noteRefusals(r.diag());
            if (r.closedSlice() != null) lastSlice = SliceSummary.of(r.closedSlice());
            publishLedgerView();
            frames.put(state.step, frame(state, r.diag(), Health.RUNNING));
            // Only the run-ahead pair can still be published (3.6); the published pair is held by reference. Pruning here
            // keeps a long catch-up (up to 1,920 fast steps) from holding a whole-planet frame per step.
            frames.headMap(state.step - KEPT_FRAMES).clear();
            long frameTick = state.step * AtmosState.STEP_TICKS;
            if (health == Health.PAUSED) {
                // Paused steps are not skipped (3.9): the resume is a catch-up like a sleep, not a lag.
                health = Health.CATCHING_UP;
                reason = "resuming after a pause";
                quietUntil = Math.max(quietUntil, in.targetWeatherTick());
            }
            long lag = in.targetWeatherTick() - frameTick;
            if (lag > LAG_WARN_TICKS && frameTick >= Math.max(in.catchUpUntil(), quietUntil)) {
                if (!lagWarned) {
                    lagWarned = true;
                    RealisticWorldgen.LOGGER.warn("[atmosphere] {}: the worker is {} ticks behind the weather clock", name, lag);
                }
            } else if (lag <= AtmosphereScheduler.NORMAL_SPAN) {
                lagWarned = false;
            }
            refresh(in);
            return true;
        }

        /** 3.9: count, log (throttled), retry from the same input, pause and tell the operators. */
        private void failed(long k, StepInput input, String why, RuntimeException error, boolean ledgerTouched, Input in) {
            rejected++;
            AtmosphereScheduler.FailureOutcome fo = AtmosphereScheduler.stepFailed(sched, in.gameTick());
            sched = fo.state();
            retryInput = input;
            if (ledgerTouched) {
                // The ledger may hold part of the step's water: retrying into it would book that water twice. Continue from
                // a fresh ledger that carries the closed slices, the consumer registrations and the watched cells over; the
                // open slice (which the failed step's partial deposit is mixed into) is dropped and its deposited ticks are
                // declared a GAP, counted and credited dry (3.9, P3-2). Never a silent swap: consumers see the gap.
                PrecipitationLedger old = stepper.ledger();
                PrecipitationLedger fresh = old == null ? null : PrecipitationLedger.continueAfterFailedStep(old, statics,
                        model, k * AtmosState.STEP_TICKS, "step " + k + " failed after the ledger began it");
                if (old != null && fresh == null) {
                    // The ledgers cannot be joined (never expected: same model): a fresh run, with the epoch moved so the
                    // router counts the gap from the old run's last closed tick; the registrations still carry over.
                    fresh = PrecipitationLedger.of(statics, model, k * AtmosState.STEP_TICKS);
                    for (Map.Entry<String, Long> e : old.store().consumersSnapshot().entrySet()) {
                        fresh.register(e.getKey(), e.getValue());
                    }
                    priorClosedThrough = old.store().openStartTick();
                    runEpoch++;
                    RealisticWorldgen.LOGGER.error("[atmosphere] {}: step {} failed and the ledger could not carry its closed "
                            + "slices; starting a new ledger run", name, k);
                } else if (old != null) {
                    ledgerGaps++;
                    RealisticWorldgen.LOGGER.warn("[atmosphere] {}: step {} failed after the ledger began it; the ledger keeps "
                            + "its closed slices and declares ticks {} to {} a gap (credited dry)", name, k,
                            old.store().openStartTick(), fresh.ledgerTick());
                } else {
                    fresh = PrecipitationLedger.of(statics, model, k * AtmosState.STEP_TICKS);
                }
                stepper.useLedger(fresh);
                publishLedgerView();
            }
            if (fo.logError()) {
                RealisticWorldgen.LOGGER.error("[atmosphere] {}: step {} failed and will be retried: {} (state digest {}); "
                        + "the previous frame stays published", name, k, why, digestHex(state), error);
            }
            if (fo.pausedNow()) {
                long until = fo.state().health().pausedUntilGameTick();
                markPaused(until, in.gameTick(), in);
                operatorMessage.set(fo.pausedForRestart()
                        ? "the atmosphere failed repeatedly on " + name + " and is paused; it is rebuilt at the next hourly slot "
                        + "(or at once with /planet atmosphere restart)."
                        : "the atmosphere failed repeatedly on " + name + " and is paused for 5 minutes.");
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: paused {} after repeated failures: {}", name,
                        fo.pausedForRestart() ? "until restart" : "until game tick " + until, why);
            } else {
                refresh(in);
            }
        }

        /** Marks the snapshot stale (3.9): the frames stay, the health and the counters are refreshed. */
        private void markPaused(long until, long now, Input in) {
            boolean forever = until == AtmosphereScheduler.FOREVER;
            health = forever ? Health.PAUSED_UNTIL_RESTART : Health.PAUSED;
            reason = forever ? "paused after three pauses in one game day"
                    : "paused after repeated failures until game tick " + until;
            if (staleSince == Long.MIN_VALUE) staleSince = now;
            status = reason;
            refresh(in);
        }

        private void publish(long bracketTick, Input in) {
            long ka = Math.floorDiv(bracketTick, (long) AtmosState.STEP_TICKS);
            publishedA = frameFor(ka);
            publishedB = frameFor(ka + 1);
            publishedBracket = bracketTick;
            controller = controllerOf(state);
            staleSince = Long.MIN_VALUE;
            boolean exact = frames.containsKey(ka) && frames.containsKey(ka + 1);
            health = exact ? Health.RUNNING : Health.CATCHING_UP;
            reason = exact ? "" : "holding the nearest frames until the pair exists";
            status = exact ? "running" : "catching up";
            frames.headMap(ka - 1).clear();
            refresh(in);
        }

        /** The snapshot before the first publication after a restore: the held frame of the restored state. */
        private void publishHeld(Input in) {
            WeatherFrame f = frames.lastEntry().getValue();
            publishedA = f;
            publishedB = f;
            controller = controllerOf(state);
            refresh(in);
        }

        private void refresh(Input in) {
            if (publishedA == null) {
                WeatherFrame f = frames.isEmpty() ? null : frames.firstEntry().getValue();
                publishedA = f;
                publishedB = f;
            }
            if (controller == null && state != null) controller = controllerOf(state);
            AtmosphereScheduler.Health h = sched == null ? AtmosphereScheduler.Health.fresh() : sched.health();
            Health shown = health;
            if (shown == Health.RUNNING
                    && in.targetWeatherTick() - sched.frameTick() > AtmosphereScheduler.NORMAL_SPAN) {
                shown = Health.CATCHING_UP;
            }
            // The newest committed frame, published by this same volatile swap as soon as the worker commits it (P2-2).
            WeatherFrame ahead = frames.isEmpty() ? publishedB : frames.lastEntry().getValue();
            snapshot = new AtmosphereSnapshot(shown, reason, publishedA, publishedB, ahead,
                    sched == null ? 0 : sched.committedStep(), in.targetWeatherTick(), publishedBracket, staleSince,
                    steps, rejected, sanitised, h.failures(), h.pauses(), median(), max(), lastClosure, lastDay,
                    lastSlice, controller);
        }

        private static AtmosphereSnapshot withHealth(AtmosphereSnapshot s, Health h, String why, long staleSince) {
            return new AtmosphereSnapshot(h, why, s.frameA(), s.frameB(), s.frameAhead(), s.committedStep(), s.targetWeatherTick(),
                    s.publishedBracketTick(), staleSince, s.steps(), s.rejectedSteps(), s.sanitisedValues(),
                    s.failures(), s.pauses(), s.medianStepMs(), s.maxStepMs(), s.lastClosureError(), s.lastDay(),
                    s.lastSlice(), s.controller());
        }

        /** The frame of a step, else the nearest earlier one, else the nearest later one (a held frame, 3.6). */
        private WeatherFrame frameFor(long k) {
            WeatherFrame f = frames.get(k);
            if (f != null) return f;
            Map.Entry<Long, WeatherFrame> e = frames.floorEntry(k);
            if (e == null) e = frames.ceilingEntry(k);
            return e == null ? null : e.getValue();
        }

        // ---- frames ----

        /** Frame {@code k + 1} from step {@code k}'s result: its state and the diagnostics of the step that produced it. */
        WeatherFrame frame(AtmosState s, AtmosDiagnostics d, Health h) {
            long tick = s.step * AtmosState.STEP_TICKS;
            long sun = Math.floorMod(d.sunTick + d.span, (long) Year.TICKS_A_DAY);
            return FrameQuantizer.build(s, d, grid, sourceId, season(tick), sun / (float) Year.TICKS_A_DAY, h.code);
        }

        /**
         * A frame with no diagnosed weather (3.5): the state's own temperature, humidity, objects and terrain, calm wind,
         * no cloud cover and no precipitation; the base and the equilibrium level at the dew-point LCL; the day climate
         * {@code Tday} from the climatology. Used for the climatology frame of the spin-up and the held frame of a
         * restored state until its first stepped frame exists.
         */
        WeatherFrame calmFrame(AtmosState s, long tick, long sunTick, Health h) {
            int n = grid.count();
            AtmosDiagnostics d = new AtmosDiagnostics(n);
            for (int i = 0; i < n; i++) {
                double ts = Float.isFinite(s.ts[i]) ? s.ts[i] : 15.0;
                double rh = AtmosMath.rh(s.q[i], ts);
                rh = Double.isFinite(rh) ? AtmosMath.clamp(rh, 0, 1) : 0.5;
                d.rh[i] = (float) rh;
                d.hMeanY[i] = statics.hMeanY(i);
                float lcl = (float) CloudGeometry.lclBlocks(ts, rh);
                d.lcl[i] = lcl;
                d.el[i] = lcl;
                d.tDay[i] = (float) AtmosClimatology.tDay(statics.tModel(i), statics.latC(i), tick);
            }
            d.step = s.step;
            d.sunTick = sunTick;
            d.motionScale = latest.motionScale();
            return FrameQuantizer.build(s, d, grid, sourceId, season(tick),
                    Math.floorMod(sunTick, (long) Year.TICKS_A_DAY) / (float) Year.TICKS_A_DAY, h.code);
        }

        private static float season(long tick) {
            return Math.floorMod(tick, Year.TICKS) / (float) Year.TICKS;
        }

        private long sunNow(Input in, long frameTick) {
            return AtmosphereScheduler.sunTick(in.observedDayTime(), in.targetWeatherTick(), frameTick,
                    in.observation() == WeatherClock.Observation.FROZEN);
        }

        /** {@code K} at each atmos cell centre through the ledger, and the deficit in years of rain (2.10). */
        private Controller controllerOf(AtmosState s) {
            int n = grid.count();
            float[] k = new float[n], dy = new float[n];
            PrecipitationLedger ledger = stepper.ledger();
            AtmosTopology topo = statics.topology();
            for (int i = 0; i < n; i++) {
                double x = topo.blockX(grid.x(i)), z = topo.blockZ(grid.z(i));
                k[i] = ledger == null ? 1f : (float) ledger.kAt(s, x, z);
                double p = statics.pAnn(i);
                double y = p > 0 ? s.deficit[i] / p : 0;
                dy[i] = Double.isFinite(y) ? (float) y : 0f;
            }
            return new Controller(topo, k, dy);
        }

        // ---- the journal (3.6; empty in phase 1, commands arrive in phase 2) ----

        private List<Perturbation> journalFor(long k, int span) {
            long end = k + span / AtmosState.STEP_TICKS;
            List<Perturbation> out = new ArrayList<>();
            for (Perturbation p : journal) if (p.applyStep >= k && p.applyStep < end) out.add(p);
            return out;
        }

        private void dropJournal(long k, int span) {
            long end = k + span / AtmosState.STEP_TICKS;
            journal.removeIf(p -> p.applyStep < end);
        }

        // ---- statistics ----

        private void book(long k, StepResult r) {
            long day = Math.floorDiv(k * AtmosState.STEP_TICKS, (long) Year.TICKS_A_DAY);
            if (day != dayIndex) {
                if (dayIndex != Long.MIN_VALUE && daySteps > 0) {
                    double delivered = dayRaw + dayCtrl;
                    lastDay = new DayBudget(dayIndex, daySteps, dayRaw, dayCtrl, dayRaw > 0 ? dayNudgeAbs / dayRaw : 0,
                            delivered > 0 ? dayCtrlAbs / delivered : 0, dayWorst);
                }
                dayIndex = day;
                daySteps = 0;
                dayRaw = dayCtrl = dayCtrlAbs = dayNudgeAbs = dayWorst = 0;
            }
            WaterBudget b = stepper.budget();
            daySteps++;
            dayRaw += b.rawDeposits();
            dayCtrl += b.controllerSource();
            dayCtrlAbs += Math.abs(b.controllerSource());
            dayNudgeAbs += b.absolute(WaterBudget.Term.NUDGE);
            if (!(r.closureError() <= dayWorst)) dayWorst = r.closureError();
        }

        private double median() {
            if (timingCount == 0) return 0;
            double[] t = Arrays.copyOf(timing, timingCount);
            Arrays.sort(t);
            return timingCount % 2 == 1 ? t[timingCount / 2] : 0.5 * (t[timingCount / 2 - 1] + t[timingCount / 2]);
        }

        private double max() {
            double m = 0;
            for (int i = 0; i < timingCount; i++) m = Math.max(m, timing[i]);
            return m;
        }

        // ---- persistence (3.7) ----

        /**
         * The payload of the committed state {@code S_k}: the state, the input of its next step, the ledger as it stands
         * after the step that produced {@code S_k}, the journal and the counters. Null (one WARN) when the codec refuses.
         */
        byte[] encode(Input in) {
            if (state == null || stepper == null || stepper.ledger() == null || sched == null) return null;
            StepInput next = nextInput(in);
            AtmosCodec.ServiceCounters counters = new AtmosCodec.ServiceCounters(steps, sanitised, rejected, sched.health());
            byte[] bytes = AtmosCodec.encode(state, next, stepper.ledger(), journal, counters, sourceId);
            if (bytes == null && !encodeWarned) {
                encodeWarned = true;
                RealisticWorldgen.LOGGER.warn("[atmosphere] {}: the atmosphere could not be encoded for saving", name);
            }
            return bytes;
        }

        /** The input the next step would take now (the retry input after a failure), so a reload repeats it exactly. */
        StepInput nextInput(Input in) {
            long k = state.step;
            if (retryInput != null && retryInput.step() == k) return retryInput;
            if (savedNext != null && savedNext.step() == k) return in.restoreRules(savedNext);
            long frameTick = k * AtmosState.STEP_TICKS;
            long target = Math.max(0, in.targetWeatherTick());
            boolean fast = target - frameTick > AtmosphereScheduler.FAST_BACKLOG_TICKS
                    && Math.floorMod(frameTick, AtmosphereScheduler.FAST_SPAN) == 0;
            int span = (int) (fast ? AtmosphereScheduler.FAST_SPAN : AtmosphereScheduler.NORMAL_SPAN);
            return new StepInput(k, span, sunNow(in, frameTick), journalFor(k, span), in.naturalGenesis(), in.motionScale());
        }

        private static String digestHex(AtmosState s) {
            try {
                return HexFormat.of().formatHex(s.digest(), 0, 8);
            } catch (RuntimeException e) {
                return "unavailable";
            }
        }

        // ---- test access ----

        /** Tests only: run at the start of every turn; may throw. */
        volatile Runnable turnProbe;

        AtmosState state() {
            return state;
        }

        AtmosphereScheduler.State scheduler() {
            return sched;
        }

        AtmosphereStepper stepper() {
            return stepper;
        }

        int frameCount() {
            return frames.size();
        }
    }
}
