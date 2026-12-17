package org.realisticworldgen.fabric;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

/**
 * Contains a failing weather tick handler so one bad value cannot crash the whole world tick.
 *
 * <p>Policy, per level and per service: a {@link RuntimeException} is logged with its stack trace at most once per
 * {@link #LOG_INTERVAL_TICKS} and every failure is counted. When {@link #FAILURE_LIMIT} failures land within
 * {@link #FAILURE_WINDOW_TICKS}, the service is paused on that level for {@link #PAUSE_TICKS}, one operator line is
 * sent, and it resumes afterwards with a clean failure history. {@link Error} is never caught. Callers must not wrap
 * the full-snow, snow-migration or river-flow lifecycles, which handle their own failures transactionally.
 *
 * <p>Called only from the server thread. The game time passed in is the fake clock used by the tests.
 */
public final class WeatherTickGuard {
    public static final long LOG_INTERVAL_TICKS = 12_000L;
    public static final long FAILURE_WINDOW_TICKS = 1_200L;
    public static final int FAILURE_LIMIT = 3;
    public static final long PAUSE_TICKS = 6_000L;

    /** Output side: logging and operator chat. Production uses {@link WeatherTickGuardReports}. */
    public interface Reporter {
        /**
         * A logged failure. {@code skipped} counts failures since the previous logged one that were not logged.
         */
        void failed(String service, Object levelKey, long skipped, Throwable error);

        /** The service is paused on this level until {@code resumeTick}. */
        void paused(String service, Object levelKey, long resumeTick);
    }

    private static final WeatherTickGuard SHARED = new WeatherTickGuard(new WeatherTickGuardReports());

    private final Reporter reporter;
    private final WeakHashMap<Object, Map<String, Service>> levels = new WeakHashMap<>();

    public WeatherTickGuard(Reporter reporter) {
        this.reporter = Objects.requireNonNull(reporter, "reporter");
    }

    /** Runs one weather tick body for one level under the shared guard. */
    public static void run(Object levelKey, String service, long gameTime, Runnable body) {
        SHARED.execute(levelKey, service, gameTime, body);
    }

    public synchronized void execute(Object levelKey, String service, long gameTime, Runnable body) {
        Objects.requireNonNull(levelKey, "levelKey");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(body, "body");
        var state = levels.computeIfAbsent(levelKey, key -> new HashMap<>()).computeIfAbsent(service, key -> new Service());
        if (state.paused) {
            if (gameTime < state.resumeTick) return;
            state.paused = false;
            state.failures.clear();
        }
        try {
            body.run();
        } catch (RuntimeException error) {
            fail(levelKey, service, gameTime, state, error);
        }
    }

    /** Total failures this service has had on this level since the level was first guarded. */
    public synchronized long failureCount(Object levelKey, String service) {
        var byService = levels.get(levelKey);
        if (byService == null) return 0L;
        var state = byService.get(service);
        return state == null ? 0L : state.total;
    }

    private void fail(Object levelKey, String service, long gameTime, Service state, RuntimeException error) {
        state.total++;
        state.failures.removeIf(tick -> tick > gameTime || gameTime - tick > FAILURE_WINDOW_TICKS);
        state.failures.addLast(gameTime);
        if (!state.logged || gameTime < state.lastLogTick || gameTime - state.lastLogTick >= LOG_INTERVAL_TICKS) {
            state.logged = true;
            state.lastLogTick = gameTime;
            long skipped = state.skipped;
            state.skipped = 0L;
            reporter.failed(service, levelKey, skipped, error);
        } else {
            state.skipped++;
        }
        if (state.failures.size() >= FAILURE_LIMIT) {
            state.failures.clear();
            state.paused = true;
            state.resumeTick = gameTime + PAUSE_TICKS;
            reporter.paused(service, levelKey, state.resumeTick);
        }
    }

    private static final class Service {
        final ArrayDeque<Long> failures = new ArrayDeque<>();
        long total;
        long skipped;
        boolean logged;
        long lastLogTick;
        boolean paused;
        long resumeTick;
    }
}
