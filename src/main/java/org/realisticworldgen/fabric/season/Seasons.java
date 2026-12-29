package org.realisticworldgen.fabric.season;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.fabric.WeatherClockSavedData;
import org.realisticworldgen.fabric.WeatherClockService;
import org.realisticworldgen.fabric.WeatherTickGuard;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonSetPlan;

import java.util.concurrent.ConcurrentHashMap;

/** The season server API (SEASONS.md 3.1): one published snapshot per planet level, written once per level tick on the
 *  server thread from the weather clock's canonical processed tick and read by any thread.
 *
 *  <p>{@link #tick(LevelAccessor)} NEVER calls {@code WeatherClockService.observe} (a synchronized server-thread transaction
 *  that reads {@code DataStorage}): it reads the snapshot, so worldgen threads and {@code LevelAccessor} callers are safe. For a
 *  {@code WorldGenRegion} it goes through {@code getLevel()}; for a client level it asks the hook the client installs
 *  ({@link ClientClock}). Before the first snapshot of a level (the first server tick) it answers the identity calendar on the
 *  day clock, which is what every reader saw before this class existed.</p> */
public final class Seasons {
    /** What one level publishes: the processed weather tick (canonical, a multiple of 20), the ticks still pending in the
     *  weather clock, the calendar and the sun offset from the same observation. */
    public record Snapshot(long processedWeatherTick, long pendingTicks, SeasonCalendar calendar, long sunOffsetTicks) {
        public Snapshot(long processedWeatherTick, long pendingTicks, SeasonCalendar calendar) {
            this(processedWeatherTick, pendingTicks, calendar, 0);
        }

        public Snapshot {
            if (calendar == null) throw new IllegalArgumentException("calendar required");
        }

        public long seasonTick() {return calendar.seasonTick(processedWeatherTick);}
        public int rateMilli() {return calendar.rateMilli(processedWeatherTick);}
        /** True while the weather clock still owes more than one day (3.2: a second command must not plan from a stale tick). */
        public boolean catchingUp() {return pendingTicks > SeasonSetPlan.CATCHING_UP_TICKS;}
        /** Seconds the weather clock's own drain still needs, at its per-tick cap. */
        public double drainSecondsLeft() {
            return pendingTicks / (double) SeasonSetPlan.CLOCK_DRAIN_TICKS_PER_TICK / SeasonSetPlan.SERVER_TICKS_PER_SECOND;
        }
    }

    /** The client's side of the clock, installed by {@code SeasonClient}. */
    public interface ClientClock {
        /** True once a {@code season_clock_v1} has arrived. */
        boolean present();
        long tick(long clientGameTime);
        int rateMilli();
        boolean catchingUp();
        boolean effectsEnabled();
    }

    /** Whole days from tick 0 of the day clock: compass-north local phase .1875 (3.3) is calendar phase .6875 = 22 days on the
     *  planes (tick 528,000); on a cube the two conventions agree and it is 6 days (tick 144,000). */
    public static final long NEW_WORLD_START_DAYS_PLANES = 22L, NEW_WORLD_START_DAYS_CUBE = 6L;

    private static final ConcurrentHashMap<ResourceKey<Level>, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();
    private static volatile ClientClock clientClock;

    private Seasons() {}

    /** The JVM flag {@code -Drwg.seasons=off}: the season service and packets do not start and {@code /season} answers
     *  "disabled"; the calendar still exists (identity), so nothing else changes. */
    public static boolean serviceEnabled() {
        return !"off".equalsIgnoreCase(System.getProperty("rwg.seasons"));
    }

    public static void setClientClock(ClientClock clock) {
        clientClock = clock;
    }

    // ---------------------------------------------------------------- reads

    /** The snapshot a server level published, or null before its first tick (or on a non-planet level). */
    public static Snapshot snapshotOf(ServerLevel level) {
        return level == null ? null : SNAPSHOTS.get(level.dimension());
    }

    private static ServerLevel serverLevel(LevelAccessor level) {
        if (level instanceof ServerLevel s) return s;
        if (level instanceof WorldGenRegion r) return r.getLevel();
        return null;
    }

    /** The season tick: the calendar at the processed weather tick. Safe on any thread. */
    public static long tick(LevelAccessor level) {
        var server = serverLevel(level);
        if (server != null) {
            var snapshot = snapshotOf(server);
            return snapshot != null ? snapshot.seasonTick() : server.getDefaultClockTime();
        }
        var client = clientClock;
        if (client != null && client.present()) return client.tick(level.getGameTime());
        return level instanceof Level l ? l.getDefaultClockTime() : 0L;
    }

    /** The year phase at the northern reference, 0..1 from the turn of the northern spring. */
    public static float phase(LevelAccessor level) {
        return Year.phase(tick(level));
    }

    /** The year phase a place reads: the far side of the equator is half a year out of step (season latitude of its cell, 3.4). */
    public static float localPhase(LevelAccessor level, BlockPos pos) {
        return localSeason(tick(level), seasonLatitude(level, pos) < 0);
    }

    /** The year phase a place on one side of the equator reads at a season tick (moved here from
     *  {@code SeasonalCanopyProvenanceService}, SN-6a): the southern side is half a year out of step. Pure. */
    public static float localSeason(long seasonTick, boolean southern) {
        float phase = Year.phase(seasonTick);
        return southern ? (phase + .5F) % 1F : phase;
    }

    public static SeasonCalendar.Season season(LevelAccessor level, BlockPos pos) {
        return SeasonCalendar.Season.ofPhase(localPhase(level, pos));
    }

    /** The calendar's rate as a multiplier (1 = a year of 32 days, 0 = locked). */
    public static double rate(LevelAccessor level) {
        return rateMilli(level) / 1000.0;
    }

    /** The calendar's rate in thousandths (1000 = a year of 32 days). */
    public static int rateMilli(LevelAccessor level) {
        var server = serverLevel(level);
        if (server != null) {
            var snapshot = snapshotOf(server);
            return snapshot != null ? snapshot.rateMilli() : SeasonCalendar.RATE_NORMAL_MILLI;
        }
        var client = clientClock;
        return client != null && client.present() ? client.rateMilli() : SeasonCalendar.RATE_NORMAL_MILLI;
    }

    public static boolean catchingUp(LevelAccessor level) {
        var server = serverLevel(level);
        if (server != null) {
            var snapshot = snapshotOf(server);
            return snapshot != null && snapshot.catchingUp();
        }
        var client = clientClock;
        return client != null && client.present() && client.catchingUp();
    }

    /** Season latitude of a position: {@code PlanetGrid.latitude} of its cell (3.4), 0 where there is no planet behind the level. */
    public static double seasonLatitude(LevelAccessor level, BlockPos pos) {
        var planet = MobSpawns.planet(level);
        if (planet == null) return 0.0;
        return planet.grid.latitude(planet.grid.cellAt(pos.getX(), pos.getZ()));
    }

    /** Publishes a snapshot for a level without the weather clock: the helper tests (and only tests) use to put a calendar
     *  in front of the readers. The one real publisher is {@link #register}'s END_LEVEL_TICK handler. */
    public static void install(ResourceKey<Level> dimension, Snapshot snapshot) {
        if (snapshot == null) SNAPSHOTS.remove(dimension);
        else SNAPSHOTS.put(dimension, snapshot);
    }

    // ---------------------------------------------------------------- new worlds

    /** The day-clock tick a new world opens on (3.3): 528,000 on the planes, 144,000 on a cube, time of day kept. */
    public static long newWorldStartTick(long currentDayTick, boolean cube) {
        long days = cube ? NEW_WORLD_START_DAYS_CUBE : NEW_WORLD_START_DAYS_PLANES;
        return days * Year.TICKS_A_DAY + Math.floorMod(currentDayTick, Year.TICKS_A_DAY);
    }

    /** True for a level that has never run: no weather clock record, game time 0 and still inside day 0 of the clock. */
    static boolean isNewWorld(boolean weatherClockInitialized, long gameTime, long dayTick) {
        return !weatherClockInitialized && gameTime == 0L && dayTick >= 0L && dayTick < Year.TICKS_A_DAY;
    }

    private static void openNewWorldInSpring(ServerLevel level) {
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        boolean initialized = level.getDataStorage().computeIfAbsent(WeatherClockSavedData.TYPE).initialized();
        long day = level.getDefaultClockTime();
        if (!isNewWorld(initialized, level.getGameTime(), day)) return;
        boolean cube = generator.model().grid.config.topology() == PlanetConfig.Topology.CUBE;
        long at = newWorldStartTick(day, cube);
        level.dimensionType().defaultClock().ifPresent(clock -> {
            if (level.clockManager() instanceof net.minecraft.world.clock.ServerClockManager clocks) clocks.setTotalTicks(clock, at);
        });
        RealisticWorldgen.LOGGER.info("[season] new world opens at day-clock tick {} (day {} of {}, compass-north spring)",
                at, at / Year.TICKS_A_DAY + 1, Year.DAYS);
    }

    // ---------------------------------------------------------------- register

    /** The one hub line: rule, packets, command, the per-level snapshot and the new-world start. */
    public static void register() {
        SeasonRules.register();
        SeasonClockPackets.register();
        SeasonFieldPackets.register();
        SeasonCommands.register();
        SeasonService.register();
        ServerLevelEvents.LOAD.register((server, level) -> WeatherTickGuard.run(level, "Seasons.newWorld", level.getGameTime(),
                () -> openNewWorldInSpring(level)));
        ServerTickEvents.END_LEVEL_TICK.register(level -> WeatherTickGuard.run(level, "Seasons", level.getGameTime(), () -> publish(level)));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> SNAPSHOTS.clear());
    }

    private static void publish(ServerLevel level) {
        if (!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return;
        var advance = WeatherClockService.observe(level);
        var data = level.getDataStorage().computeIfAbsent(SeasonCalendarSavedData.TYPE);
        long processed = advance.canonicalProcessedTick();
        long prior = advance.beforeProcessedTick();
        data.set(data.calendar().forPlay(prior - prior % 20L).prune(processed));
        var snapshot = new Snapshot(processed, advance.pendingTicks(), data.calendar(), advance.sunOffsetTicks());
        SNAPSHOTS.put(level.dimension(), snapshot);
        SeasonClockPackets.tick(level, snapshot, advance.observation());
    }

    /** Replaces a level's calendar (a later task's rate change) and republishes at once, so the next read sees it. */
    static void setCalendar(ServerLevel level, SeasonCalendar calendar) {
        level.getDataStorage().computeIfAbsent(SeasonCalendarSavedData.TYPE).set(calendar);
        var old = snapshotOf(level);
        if (old != null) SNAPSHOTS.put(level.dimension(), new Snapshot(old.processedWeatherTick(), old.pendingTicks(), calendar, old.sunOffsetTicks()));
    }
}
