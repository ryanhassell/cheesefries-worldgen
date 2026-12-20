package org.realisticworldgen.fabric;

import net.minecraft.commands.arguments.BooleanArgument;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.gamerules.GameRuleType;
import net.minecraft.world.level.gamerules.GameRuleTypeVisitor;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.DryWashSurge;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.PrecipitationSource;
import org.realisticworldgen.planet.SlotCanyons;
import org.realisticworldgen.planet.StonyDesert;
import org.realisticworldgen.planet.atmosphere.CellPrecipitation;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.atmosphere.LedgerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;

/**
 * The per-level service around the {@link PrecipitationRouter} (PHASE3-TASKS P3-3): saved data, the ledger source the
 * router reads, the clock that resumes the ledger after a GAP, the one-day fallback to a GAP, the watch manager of
 * section 1, consumer registration and save acknowledgement, the {@code /planet hydrology} replies and the
 * {@code rwgFlashFloods} toggle that {@link FloodToggles} asks.
 *
 * <p><b>The ledger is the only authority.</b> A new planet level starts {@code (0, LEDGER)}, a cube {@code (0, GAP)}; a
 * level whose saved router cannot be decoded (a world from before M2, whose router holds the retired catalog mode) is
 * logged once and starts dry {@code (0, GAP)} until the atmosphere runs and the ledger resumes. There is no switch to
 * schedule, no catalog to build and no fallback to anything but a counted GAP.
 *
 * <p>Hooks confirmed with {@code javap} on the 26.3 jars (named in the commit): game rules are a registry
 * ({@code BuiltInRegistries.GAME_RULE}; {@code new GameRule(category, type, argument, visitor, codec, command result,
 * default, features)}; {@code ServerLevel.getGameRules().get/set}); the after-save hook is Fabric's
 * {@code ServerLifecycleEvents.BEFORE_SAVE/AFTER_SAVE} ({@code onAfterSave(MinecraftServer, boolean flush, boolean force)},
 * fired from fabric-lifecycle-events-v1's {@code MinecraftServerMixin} around {@code MinecraftServer.saveAllChunks}).
 * <b>The game rule is NOT registered by default.</b> Registering a rule makes {@code GameRules} reset it into every
 * level's {@code game_rules} saved data, which dirties that file and writes the new key in every world,
 * including the ones that never wrote a router, and a pre-P3 jar may fail to decode the unknown registry id. So the live binding is the
 * {@link PrecipitationRouterSavedData} toggle behind {@code /planet hydrology set rwgFlashFloods} (written only when an
 * operator turns floods off). {@code -Drwg.hydrology.gamerule=true} registers the rule anyway; that gives up the pre-P3
 * rollback of every world that loads with it.
 */
public final class PrecipitationRouterService {
    private PrecipitationRouterService() {}

    public static final String FLASH_FLOODS = "rwgFlashFloods";
    /** {@code -Drwg.hydrology.gamerule=true} registers the game rule (off by default: it writes a key into every world's game_rules). */
    public static final String GAMERULE_PROPERTY = "rwg.hydrology.gamerule";
    /** The router's clock is checked this often (server ticks). */
    public static final long CHECK_TICKS = 20;

    // ================================================================================================================
    // The pure driver: what a router does as its clock advances (tested without a server)

    /** What the service knows at one check. */
    public record Facts(long now, boolean atmosphereRunning, boolean viewAvailable, long ledgerTick, long closedThrough,
                        boolean gapBeforeSwitch, boolean propertyEnabled, long firstClosedOfRun, boolean engineAbsent) {
        /** The facts of a level whose atmosphere is not known to be absent and whose run's first slice is not known. */
        public Facts(long now, boolean atmosphereRunning, boolean viewAvailable, long ledgerTick, long closedThrough,
                     boolean gapBeforeSwitch, boolean propertyEnabled) {
            this(now, atmosphereRunning, viewAvailable, ledgerTick, closedThrough, gapBeforeSwitch, propertyEnabled, -1, false);
        }
    }

    /** What happened at one check. Every {@code FALLBACK_*} and {@code GAP_NO_ENGINE} appends a GAP; {@code RESUMED} ends one. */
    public enum Event { NONE, ACTIVATED, POSTPONED, CANCELLED, FALLBACK_STALE, FALLBACK_PROPERTY, FALLBACK_BLOCKED, GAP_NO_ENGINE, RESUMED }

    /** One level's clock logic: activation, postponement, the one-day fallback. Server thread only. */
    public static final class Driver {
        private final PrecipitationRouter router;
        private long lastLedgerTick = Long.MIN_VALUE;
        private long lastClosed;

        /** @param closedHint the last closed tick a previous session saw (or -1): the GAP start if the ledger never answers */
        public Driver(PrecipitationRouter router, long closedHint) {
            this.router = router;
            this.lastClosed = closedHint;
        }

        public long lastLedgerTick() {
            return lastLedgerTick;
        }

        public long lastClosed() {
            return lastClosed;
        }

        public Event step(Facts f) {
            if (f.viewAvailable()) {
                lastLedgerTick = Math.max(lastLedgerTick, f.ledgerTick());
                lastClosed = Math.max(lastClosed, f.closedThrough());
            }
            PrecipitationRouter.Outcome outcome = router.onTick(f.now(), f.atmosphereRunning() && f.viewAvailable(),
                    f.gapBeforeSwitch());
            switch (outcome) {
                case ACTIVATED -> {
                    // waiting is counted from the moment the ledger took over
                    lastLedgerTick = Math.max(lastLedgerTick, f.viewAvailable() ? f.ledgerTick() : f.now());
                    return Event.ACTIVATED;
                }
                case POSTPONED -> {
                    return Event.POSTPONED;
                }
                case CANCELLED -> {
                    return Event.CANCELLED;
                }
                default -> {
                }
            }
            List<PrecipitationRouter.Segment> segments = router.segments();
            PrecipitationRouter.Segment last = segments.get(segments.size() - 1);
            if (last.mode() == PrecipitationRouter.Mode.GAP) return resume(f);
            if (last.mode() != PrecipitationRouter.Mode.LEDGER || last.fromTick() > f.now()) return Event.NONE;
            if (f.engineAbsent()) return fallback(f, Event.GAP_NO_ENGINE);
            if (lastLedgerTick == Long.MIN_VALUE) lastLedgerTick = f.now();
            if (!f.propertyEnabled()) return fallback(f, Event.FALLBACK_PROPERTY);
            if (PrecipitationRouter.fallbackDue(f.now(), lastLedgerTick)) return fallback(f, Event.FALLBACK_STALE);
            return Event.NONE;
        }

        /**
         * A level whose last segment is a GAP: when the atmosphere is RUNNING again with a view, the property
         * allows the ledger, no engine is known to be absent and no switch is scheduled, the ledger comes back at the first
         * slice edge at or after the new run's first closed slice and after the weather day the consumers may already have
         * been credited dry through ({@link PrecipitationRouter#resume(long, long)}). The GAP stays in the router's list.
         * The edge is the router's rule, so {@code now} and the run's first closed tick are passed unrounded.
         */
        private Event resume(Facts f) {
            if (!f.atmosphereRunning() || !f.viewAvailable() || f.engineAbsent() || !f.propertyEnabled()
                    || router.pendingSwitch() >= 0) return Event.NONE;
            try {
                router.resume(f.now(), f.firstClosedOfRun() >= 0 ? f.firstClosedOfRun() : f.closedThrough());
                lastLedgerTick = f.ledgerTick(); // waiting is counted from the moment the ledger took over again
                return Event.RESUMED;
            } catch (IllegalStateException full) {
                return Event.NONE;
            }
        }

        private Event fallback(Facts f, Event because) {
            try {
                // closedThrough is passed unrounded: the router rounds it down to a slice edge itself
                router.fallbackToGap(lastClosed);
                return because;
            } catch (IllegalStateException full) {
                return Event.FALLBACK_BLOCKED;
            }
        }
    }

    // ================================================================================================================
    // Replies (pure, so the command tests need no server)

    public record Reply(boolean ok, String text) {}

    /** {@code /planet hydrology switch}: schedules LEDGER or says why not. */
    public static Reply switchReply(PrecipitationRouter router, long now, PrecipitationRouter.Conditions conditions) {
        PrecipitationRouter.Refusal refusal = router.schedule(now, conditions);
        if (refusal != null) return new Reply(false, "Hydrology switch refused: " + refusal.reason + ".");
        long at = router.pendingSwitch();
        return new Reply(true, "Hydrology switch to the live ledger scheduled at weather tick " + at + " (day "
                + at / PrecipitationRouter.DAY + ", at least one full day ahead). Consumers register with the ledger now. "
                + "Cancel with /planet hydrology cancel until then.");
    }

    public static Reply cancelReply(PrecipitationRouter router, long now) {
        if (router.cancel(now)) return new Reply(true, "Scheduled hydrology switch cancelled.");
        if (router.pendingSwitch() >= 0)
            return new Reply(false, "The switch at tick " + router.pendingSwitch() + " has been reached and can no longer be cancelled.");
        return new Reply(false, "No hydrology switch is scheduled.");
    }

    /** What the fallback command did, for the service to apply after the reply. */
    public record FallbackResult(Reply reply, boolean applied) {}

    public static FallbackResult fallbackReply(PrecipitationRouter router, long now, long closedThrough) {
        List<PrecipitationRouter.Segment> segments = router.segments();
        if (segments.get(segments.size() - 1).mode() != PrecipitationRouter.Mode.LEDGER)
            return new FallbackResult(new Reply(false, "The router is not on the ledger; there is nothing to fall back from."), false);
        try {
            router.fallbackToGap(closedThrough);
        } catch (IllegalStateException full) {
            return new FallbackResult(new Reply(false, "Fallback refused: " + full.getMessage() + "."), false);
        }
        List<PrecipitationRouter.Segment> after = router.segments();
        return new FallbackResult(new Reply(true, "Hydrology left the ledger: ticks from " + after.get(after.size() - 1).fromTick()
                + " are a GAP, credited dry and counted. There is no storm catalog to fall back to; the ledger "
                + "comes back by itself when the atmosphere runs again."), true);
    }

    /** What {@code /planet hydrology status} knows besides the router itself. */
    public record LedgerFacts(boolean hasView, String health, long closedThrough, long ledgerTick, int retainedSlices,
                              long compactions, long compactedSlices, long compactionBlocked, long gapsDeclared,
                              long gapTicks, int gapsHeld) {
        public static LedgerFacts none(String health) {
            return new LedgerFacts(false, health, -1, -1, 0, 0, 0, 0, 0, 0, 0);
        }

        static LedgerFacts of(LedgerView v, String health) {
            LedgerView.Counters c = v.counters();
            return new LedgerFacts(true, health, v.closedThrough(), v.ledgerTick(), v.slices().size(), c.compactions(),
                    c.compactedSlices(), c.compactionBlocked(), c.gapsDeclared(), c.gapTicks(), v.gaps().size());
        }
    }

    /** @param propertyEnabled ignored: the ledger property is gone (the parameter stays until LW-19 cuts {@code /planet hydrology}) */
    public static List<String> statusLines(PrecipitationRouter router, long now, LedgerFacts ledger,
                                           Map<String, Long> consumerCursors, boolean propertyEnabled, boolean cube) {
        List<String> out = new ArrayList<>();
        List<PrecipitationRouter.Segment> segments = router.segments();
        PrecipitationRouter.Segment last = segments.get(segments.size() - 1);
        out.add("Hydrology router: " + (cube ? "cube planet, dry (no atmosphere runs on a cube); " : "")
                + "mode " + last.mode() + " since weather tick " + last.fromTick() + ", now " + now + ", lineage "
                + String.format(Locale.ROOT, "%016x", router.lineage()) + ".");
        StringBuilder list = new StringBuilder();
        for (PrecipitationRouter.Segment s : segments) {
            if (list.length() > 0) list.append(", ");
            list.append(s.mode()).append(" from tick ").append(s.fromTick());
        }
        out.add("Segments (" + segments.size() + " of " + PrecipitationRouter.MAX_SEGMENTS + ", raw ticks, not day numbers): " + list + ".");
        if (router.pendingSwitch() >= 0)
            out.add("Switch to the ledger scheduled at tick " + router.pendingSwitch() + " (" + (router.pendingSwitch() - now)
                    + " ticks away), postponed " + router.postponements() + " of " + PrecipitationRouter.MAX_POSTPONEMENTS + " times.");
        else out.add("No switch scheduled.");
        if (ledger.hasView())
            out.add("Ledger: atmosphere " + ledger.health() + ", closed through tick " + ledger.closedThrough() + ", ledger tick "
                    + ledger.ledgerTick() + " (" + (ledger.ledgerTick() - now) + " ahead of the router clock), "
                    + ledger.retainedSlices() + " slices retained.");
        else out.add("Ledger: no view (" + ledger.health() + ").");
        if (consumerCursors.isEmpty()) out.add("Consumers: none registered yet.");
        else {
            StringBuilder c = new StringBuilder();
            for (Map.Entry<String, Long> e : new TreeMap<>(consumerCursors).entrySet()) {
                if (c.length() > 0) c.append(", ");
                long lag = ledger.hasView() ? ledger.closedThrough() - e.getValue() : -1;
                c.append(e.getKey()).append(" cursor ").append(e.getValue()).append(lag >= 0 ? " (lag " + lag + " ticks)" : " (lag unknown)");
            }
            out.add("Consumers: " + c + ".");
        }
        out.add("Compactions " + ledger.compactions() + " (" + ledger.compactedSlices() + " slices, " + ledger.compactionBlocked()
                + " blocked); gaps declared " + ledger.gapsDeclared() + " (" + ledger.gapTicks() + " ticks, " + ledger.gapsHeld() + " held).");
        boolean hasGap = false;
        for (PrecipitationRouter.Segment s : segments) hasGap |= s.mode() == PrecipitationRouter.Mode.GAP;
        if (hasGap || router.gapTicksCredited() > 0)
            out.add("A GAP segment is credited dry and counted: " + router.gapTicksCredited()
                    + " ticks credited since this level loaded. The ledger's own water for those ticks is not routed.");
        return out;
    }

    /** The note appended to {@code /planet atmosphere authority} on a level whose water follows the ledger. */
    public static String ledgerNote(PrecipitationRouter router) {
        List<PrecipitationRouter.Segment> segments = router.segments();
        if (segments.get(segments.size() - 1).mode() != PrecipitationRouter.Mode.LEDGER) return "";
        return " Water follows the live ledger (rivers, snow, soil and flash floods).";
    }

    // ================================================================================================================
    // The flash-flood toggle: the saved toggle by default; the game rule only behind -Drwg.hydrology.gamerule=true

    private static volatile GameRule<Boolean> flashFloodRule;

    /** The game rule as 26.3 builds one: a boolean in the miscellaneous category, default true. Not yet registered. */
    static GameRule<Boolean> createFlashFloodRule() {
        return new GameRule<>(GameRuleCategory.MISC, GameRuleType.BOOL, BooleanArgument.INSTANCE,
                GameRuleTypeVisitor::visitBoolean, Codec.BOOL, value -> value ? 1 : 0, Boolean.TRUE, FeatureFlagSet.of());
    }

    /** The registered rule, or null when it was not registered (the default: then the saved toggle applies). */
    public static GameRule<Boolean> flashFloodRule() {
        return flashFloodRule;
    }

    /** Whether floods push and drown in this level: bound to {@link FloodToggles#bindPush}. */
    public static boolean flashFloodsEnabled(ServerLevel level) {
        GameRule<Boolean> rule = flashFloodRule;
        if (rule != null) return level.getGameRules().get(rule);
        return level.getDataStorage().computeIfAbsent(PrecipitationRouterSavedData.TYPE).flashFloods();
    }

    /** {@code /planet hydrology set rwgFlashFloods <bool>}. */
    static Reply setFlashFloods(ServerLevel level, boolean value) {
        GameRule<Boolean> rule = flashFloodRule;
        if (rule != null) {
            level.getGameRules().set(rule, value, level.getServer());
            return new Reply(true, FLASH_FLOODS + " set to " + value + " (game rule " + rule.getIdentifier() + "; /gamerule changes it too). "
                    + (value ? "Floods push and drown again." : "Floods keep the roar and the spray but no longer push or drown."));
        }
        level.getDataStorage().computeIfAbsent(PrecipitationRouterSavedData.TYPE).setFlashFloods(value);
        return new Reply(true, FLASH_FLOODS + " set to " + value + " (saved toggle; the game rule is not registered). "
                + (value ? "Floods push and drown again." : "Floods keep the roar and the spray but no longer push or drown."));
    }

    // ================================================================================================================
    // The ledger the router reads: always the newest published view

    /** The router's ledger source: whatever view the atmosphere worker published last (a volatile read, never blocking). */
    static final class ViewSource implements PrecipitationSource.LedgerSource {
        private final ServerLevel level;

        ViewSource(ServerLevel level) {
            this.level = level;
        }

        private LedgerView view() {
            return AtmosphereService.ledgerView(level);
        }

        @Override
        public LedgerSlice slice(long sliceStartTick) {
            LedgerView v = view();
            return v == null ? null : v.slice(sliceStartTick);
        }

        @Override
        public CellPrecipitation interval(int modelCell, long fromTick, long toTick) {
            LedgerView v = view();
            return v == null ? new CellPrecipitation(0, 0, false, true) : v.interval(modelCell, fromTick, toTick);
        }

        @Override
        public LedgerDay day(int weatherDay) {
            LedgerView v = view();
            return v == null ? null : v.day(weatherDay);
        }

        @Override
        public long closedThrough() {
            LedgerView v = view();
            return v == null ? -1 : v.closedThrough();
        }

        @Override
        public long ledgerTick() {
            LedgerView v = view();
            return v == null ? -1 : v.ledgerTick();
        }
    }

    // ================================================================================================================
    // Per-level state and the Fabric glue

    private static final class State {
        final ServerLevel level;
        final PlanetModel model;
        final PrecipitationRouterSavedData data;
        final PrecipitationRouter router;
        final Driver driver;
        final HydrologyWatchPlanner planner;
        final HydrologySaveAck ack = new HydrologySaveAck();
        final Map<String, LongSupplier> consumers = new ConcurrentHashMap<>();
        final List<HydrologySaveAck.Ack> retry = new ArrayList<>();
        long lastWatchTick = Long.MIN_VALUE;
        long watchRequests, watchRefusals;
        int lastWatchCells, lastWatchDropped;

        State(ServerLevel level, PlanetModel model, PrecipitationRouterSavedData data) {
            this.level = level;
            this.model = model;
            this.data = data;
            this.router = data.router();
            this.driver = new Driver(router, data.closedThrough());
            this.planner = new HydrologyWatchPlanner(model.config.resolution(), model.config.side(),
                    model.config.topology() == PlanetConfig.Topology.WRAPPED);
            this.router.bind(new ViewSource(level));
        }

        boolean cube() {
            return model.config.topology() == PlanetConfig.Topology.CUBE;
        }
    }

    private static final Map<ServerLevel, State> STATES = new ConcurrentHashMap<>();

    /** The level's router (the dry {@code (0, GAP)} one on a level without a usable saved router), or null off-planet. */
    public static PrecipitationRouter router(ServerLevel level) {
        State s = level == null ? null : STATES.get(level);
        return s == null ? null : s.router;
    }

    /**
     * Registers a slice consumer (canopy, snow, river) by name with a supplier of its own in-memory cursor. On a level
     * already on the ledger the consumer registers with it at its own cursor (a GAP level registers when the ledger
     * resumes). The cursor supplier is read only on the server thread, at the start of a world save.
     */
    public static void registerConsumer(ServerLevel level, String name, LongSupplier cursor) {
        State s = level == null ? null : STATES.get(level);
        if (s == null || name == null || cursor == null) return;
        s.consumers.put(name, cursor);
        registerWithLedger(s, name);
    }

    private static void registerWithLedger(State s, String name) {
        long pending = s.router.pendingSwitch();
        List<PrecipitationRouter.Segment> segs = s.router.segments();
        boolean ledger = segs.get(segs.size() - 1).mode() == PrecipitationRouter.Mode.LEDGER;
        if (pending >= 0) AtmosphereService.registerLedgerConsumer(s.level, name, pending);
        else if (ledger) AtmosphereService.registerLedgerConsumer(s.level, name, s.consumers.get(name).getAsLong());
    }

    private static void registerAllWithLedger(State s) {
        for (String name : s.consumers.keySet()) registerWithLedger(s, name);
    }

    /** Whether the opt-in property asks for the game rule. */
    static boolean gameRuleRequested() {
        return "true".equalsIgnoreCase(System.getProperty(GAMERULE_PROPERTY, "false").trim());
    }

    public static void register() {
        if (gameRuleRequested()) {
            try {
                flashFloodRule = Registry.register(BuiltInRegistries.GAME_RULE,
                        Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "rwg_flash_floods"), createFlashFloodRule());
                RealisticWorldgen.LOGGER.warn("[hydrology] the {} game rule is registered (-D{}=true): every world that loads now "
                        + "writes its key into game_rules, so a pre-P3 jar may no longer load them", FLASH_FLOODS, GAMERULE_PROPERTY);
            } catch (Throwable failed) {
                flashFloodRule = null;
                RealisticWorldgen.LOGGER.warn("[hydrology] the {} game rule could not be registered ({}); using the saved toggle "
                        + "behind /planet hydrology set", FLASH_FLOODS, failed.toString());
            }
        }
        FloodToggles.bindPush(PrecipitationRouterService::flashFloodsEnabled);
        ServerLifecycleEvents.SERVER_STARTED.register(PrecipitationRouterService::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> STATES.clear());
        ServerTickEvents.END_SERVER_TICK.register(PrecipitationRouterService::tick);
        ServerLifecycleEvents.BEFORE_SAVE.register((server, flush, force) -> beforeSave());
        ServerLifecycleEvents.AFTER_SAVE.register((server, flush, force) -> afterSave());
    }

    /** The canonical weather tick at which the level's LEDGER-from-0 router was created, or 0 when none was recorded. */
    public static long ledgerOriginTick(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(PrecipitationRouterSavedData.TYPE).ledgerOriginTick();
    }

    /**
     * The router a brand-new planet level starts with, or null to keep what the saved data holds (a saved router, or the
     * dry GAP one of an existing world with no usable router: it writes no byte until the ledger resumes). New means no
     * saved router and game time 0, on a level that requests the atmosphere. A planet starts {@link PrecipitationRouter#ledgerFromZero LEDGER from tick 0}; a cube, which has no atmosphere, starts
     * {@link PrecipitationRouter#gapFromZero one GAP from tick 0} (dry and counted, no waiting).
     */
    static PrecipitationRouter newLevelRouter(boolean routerSaved, long gameTime, boolean atmosphereRequested, boolean cube,
                                              long lineage) {
        if (routerSaved || gameTime != 0 || !atmosphereRequested) return null;
        return cube ? PrecipitationRouter.gapFromZero(lineage) : PrecipitationRouter.ledgerFromZero(lineage);
    }

    private static void start(MinecraftServer server) {
        STATES.clear();
        for (ServerLevel level : server.getAllLevels()) {
            if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) continue;
            try {
                PrecipitationRouterSavedData data = level.getDataStorage().computeIfAbsent(PrecipitationRouterSavedData.TYPE);
                if (!data.discarded().isEmpty())
                    RealisticWorldgen.LOGGER.warn("[hydrology] {}: saved router ignored ({}); behaving as (0, GAP) until the ledger resumes",
                            level.dimension().identifier(), data.discarded());
                boolean cube = generator.model().config.topology() == PlanetConfig.Topology.CUBE;
                PrecipitationRouter starting = newLevelRouter(data.persisted(), level.getGameTime(),
                        AtmosphereGate.planet(level), cube,
                        ThreadLocalRandom.current().nextLong());
                if (starting != null) {
                    data.setRouter(starting);
                    // Nothing before this tick can ever have fallen: the snow send gate needs no ledger view to know it (CL-2).
                    if (!cube) data.setLedgerOriginTick(WeatherClockService.observe(level).canonicalProcessedTick());
                    RealisticWorldgen.LOGGER.info("[hydrology] {}: a new {} starts {}",
                            level.dimension().identifier(), cube ? "cube planet" : "planet",
                            cube ? "dry (one GAP from tick 0, no atmosphere runs on a cube)" : "on the live ledger (LEDGER from tick 0)");
                }
                State s = new State(level, generator.model(), data);
                STATES.put(level, s);
                if (s.data.persisted())
                    RealisticWorldgen.LOGGER.info("[hydrology] {}: router lineage {} with {} segment(s), last {}",
                            level.dimension().identifier(), String.format(Locale.ROOT, "%016x", s.router.lineage()),
                            s.router.segmentCount(), s.router.segments().get(s.router.segmentCount() - 1).mode());
            } catch (RuntimeException e) {
                RealisticWorldgen.LOGGER.error("[hydrology] {}: router not started", level.dimension().identifier(), e);
            }
        }
    }

    private static void tick(MinecraftServer server) {
        for (State s : STATES.values()) {
            ServerLevel level = s.level;
            if (s.cube()) continue;
            long game = level.getGameTime();
            if (Math.floorMod(game, CHECK_TICKS) != 0) continue;
            WeatherTickGuard.run(level, "PrecipitationRouterService", game, () -> check(s, game));
        }
    }

    private static void check(State s, long game) {
        ServerLevel level = s.level;
        var clock = WeatherClockService.observe(level);
        long now = clock.canonicalProcessedTick();
        LedgerView view = AtmosphereService.ledgerView(level);
        var snapshot = AtmosphereService.snapshot(level);
        boolean running = snapshot != null && snapshot.health() == AtmosphereService.Health.RUNNING;
        long pending = s.router.pendingSwitch();
        boolean gap = view != null && pending >= 0 && view.gapTicks(pending - PrecipitationRouter.SLICE, pending) > 0;
        Event event = s.driver.step(new Facts(now, running, view != null, view == null ? -1 : view.ledgerTick(),
                view == null ? -1 : view.closedThrough(), gap, true,
                view == null ? -1 : firstClosedOfRun(view), AtmosphereService.skippedReason(level) != null));
        if (view != null) s.data.noteLedger(view.closedThrough(), view.ledgerTick());
        if (event != Event.NONE) onEvent(s, event, now);
        retryAcks(s);
        if (s.router.modeAt(now) == PrecipitationRouter.Mode.LEDGER && Math.floorMod(game, HydrologyWatchPlanner.PERIOD_TICKS) == 0)
            watch(s, clock.targetWeatherTick());
    }

    /**
     * The first tick this view's ledger answers: the start of its oldest retained slice, or of the open slice when none has
     * closed yet (the new run's first closed slice). Never the previous run's last closed tick (that is where the GAP
     * began) and never this run's current closed tick (which would drop slices the ledger holds and can answer).
     */
    static long firstClosedOfRun(LedgerView view) {
        return Math.max(0, view.firstRetainedTick());
    }

    private static void onEvent(State s, Event event, long now) {
        s.data.changed();
        String name = s.level.dimension().identifier().toString();
        switch (event) {
            case ACTIVATED -> {
                RealisticWorldgen.LOGGER.info("[hydrology] {}: the router is on the live ledger from tick {}", name, now);
                AtmosphereService.tellOperators(s.level, "hydrology is now on the live precipitation ledger.");
                registerAllWithLedger(s);
            }
            case POSTPONED -> {
                RealisticWorldgen.LOGGER.warn("[hydrology] {}: the ledger switch moves to tick {} (postponement {})", name,
                        s.router.pendingSwitch(), s.router.postponements());
                AtmosphereService.tellOperators(s.level, "the hydrology switch to the ledger moved to tick "
                        + s.router.pendingSwitch() + " (the atmosphere was not ready).");
            }
            case CANCELLED -> {
                RealisticWorldgen.LOGGER.warn("[hydrology] {}: the ledger switch was cancelled after {} postponements", name,
                        PrecipitationRouter.MAX_POSTPONEMENTS);
                AtmosphereService.tellOperators(s.level, "the hydrology switch to the ledger was cancelled: the atmosphere "
                        + "was not ready for " + PrecipitationRouter.MAX_POSTPONEMENTS + " days. Schedule it again with /planet hydrology switch.");
            }
            case FALLBACK_STALE, FALLBACK_PROPERTY -> {
                RealisticWorldgen.LOGGER.warn("[hydrology] {}: leaving the ledger (the ledger did not answer for a weather day); "
                        + "the GAP is credited dry and counted until the atmosphere runs again", name);
                AtmosphereService.tellOperators(s.level, "hydrology left the ledger (it did not answer for one weather day). "
                        + "The gap is credited dry and counted until the atmosphere runs again.");
            }
            case GAP_NO_ENGINE -> RealisticWorldgen.LOGGER.warn("[hydrology] {}: no atmosphere runs on this level ({}); water is credited "
                    + "dry (a counted GAP) from the ledger's last closed slice edge", name, AtmosphereService.skippedReason(s.level));
            case RESUMED -> {
                RealisticWorldgen.LOGGER.info("[hydrology] {}: the atmosphere runs again; the router is back on the ledger from tick {}",
                        name, s.router.segments().get(s.router.segmentCount() - 1).fromTick());
                registerAllWithLedger(s);
            }
            case FALLBACK_BLOCKED -> RealisticWorldgen.LOGGER.error("[hydrology] {}: fallback needed but the router segment list is full", name);
            default -> {
            }
        }
    }

    private static void watch(State s, long untilBase) {
        List<double[]> players = new ArrayList<>();
        List<Integer> extra = new ArrayList<>();
        var grid = s.model.grid;
        var canyons = SlotCanyons.of(s.model);
        var desert = StonyDesert.of(s.model);
        for (ServerPlayer p : s.level.players()) {
            if (!p.isAlive()) continue;
            players.add(new double[] {p.getX(), p.getZ()});
            for (SlotCanyons.Canyon c : canyons.nearby(p.getX(), p.getZ(), 2_048))
                for (int cell : FlashFloodTrigger.catchment(grid, s.model.config, c.headX, c.headZ)) extra.add(cell);
            if (desert.reaches(p.getBlockX(), p.getBlockZ()))
                for (int cell : DryWashSurge.catchment(grid, p.getBlockX(), p.getBlockZ())) extra.add(cell);
        }
        if (players.isEmpty()) return;
        HydrologyWatchPlanner.Plan plan = s.planner.plan(players, extra.stream().mapToInt(Integer::intValue).toArray());
        s.lastWatchCells = plan.cells().length;
        s.lastWatchDropped = plan.droppedByTotal() + plan.droppedByPlayerCap();
        s.watchRequests++;
        if (plan.cells().length > 0 && !AtmosphereService.requestWatch(s.level, plan.cells(), untilBase + HydrologyWatchPlanner.UNTIL_TICKS))
            s.watchRefusals++;
    }

    // ---- save acknowledgement (BEFORE_SAVE / AFTER_SAVE) ----

    private static void beforeSave() {
        for (State s : STATES.values()) {
            if (s.consumers.isEmpty()) continue;
            Map<String, Long> cursors = new TreeMap<>();
            for (Map.Entry<String, LongSupplier> e : s.consumers.entrySet()) cursors.put(e.getKey(), e.getValue().getAsLong());
            s.ack.beforeSave(cursors);
        }
    }

    private static void afterSave() {
        for (State s : STATES.values()) {
            for (HydrologySaveAck.Ack a : s.ack.afterSave()) sendAck(s, a);
        }
    }

    private static void sendAck(State s, HydrologySaveAck.Ack a) {
        if (!AtmosphereService.acknowledgeLedgerConsumer(s.level, a.consumer(), a.throughTick())) s.retry.add(a);
    }

    private static void retryAcks(State s) {
        if (s.retry.isEmpty()) return;
        List<HydrologySaveAck.Ack> again = new ArrayList<>(s.retry);
        s.retry.clear();
        for (HydrologySaveAck.Ack a : again) sendAck(s, a);
    }

    // ---- commands ----

    private static long now(State s) {
        return WeatherClockService.observe(s.level).canonicalProcessedTick();
    }

    /** {@code /planet hydrology status}. */
    static List<String> status(ServerLevel level) {
        State s = STATES.get(level);
        if (s == null) return List.of("Hydrology router: this dimension has no planet router.");
        LedgerView view = AtmosphereService.ledgerView(level);
        var snapshot = AtmosphereService.snapshot(level);
        String health = snapshot == null ? AtmosphereService.status(level) : snapshot.health().toString();
        Map<String, Long> cursors = new TreeMap<>();
        for (Map.Entry<String, LongSupplier> e : s.consumers.entrySet()) cursors.put(e.getKey(), e.getValue().getAsLong());
        List<String> lines = new ArrayList<>(statusLines(s.router, now(s), view == null ? LedgerFacts.none(health) : LedgerFacts.of(view, health),
                cursors, true, s.cube()));
        lines.add("Watch: " + s.lastWatchCells + " cells last asked (" + s.lastWatchDropped + " over the caps), " + s.watchRequests
                + " requests, " + s.watchRefusals + " refused. " + FLASH_FLOODS + " is " + flashFloodsEnabled(level)
                + (flashFloodRule == null ? " (saved toggle)." : " (game rule)."));
        if (!s.data.persisted()) lines.add("The router has not changed since this level loaded: it is the in-memory default and nothing is saved.");
        return lines;
    }

    /** {@code /planet hydrology switch}: there is nothing to switch to (the command goes with LW-19). */
    static Reply switchNow(ServerLevel level) {
        if (STATES.get(level) == null) return new Reply(false, "This dimension has no planet router.");
        return new Reply(false, "Hydrology switch refused: every planet level already runs on the live ledger.");
    }

    /** {@code /planet hydrology cancel}: no switch is ever scheduled (the command goes with LW-19). */
    static Reply cancelNow(ServerLevel level) {
        if (STATES.get(level) == null) return new Reply(false, "This dimension has no planet router.");
        return new Reply(false, "No hydrology switch is scheduled.");
    }

    static Reply fallbackNow(ServerLevel level) {
        State s = STATES.get(level);
        if (s == null) return new Reply(false, "This dimension has no planet router.");
        FallbackResult r = fallbackReply(s.router, now(s), s.driver.lastClosed());
        if (r.applied()) s.data.changed();
        return r.reply();
    }

    static Reply setToggle(ServerLevel level, String name, boolean value) {
        if (!FLASH_FLOODS.equals(name)) return new Reply(false, "Unknown hydrology toggle '" + name + "'; the only one is " + FLASH_FLOODS + ".");
        return setFlashFloods(level, value);
    }

    /** The note for {@code /planet atmosphere authority} on this level (empty when the water is not on the ledger). */
    public static String authorityNote(ServerLevel level) {
        State s = level == null ? null : STATES.get(level);
        return s == null ? "" : ledgerNote(s.router);
    }
}
