package org.realisticworldgen.client;

import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client's crash guard for the live atmosphere weather. Since the atmosphere is the default authority, an exception
 * in any of its client classes (the view, the facade, the sky, the precipitation forms, the cloud source, the storm audio)
 * would otherwise become a crash on every world load.
 *
 * <p>The guard sits at the boundaries that are called once per frame or tick (packet receivers, level ticks, the
 * per-frame resolver of the precipitation mixins, the cloud hooks), never per particle. On the FIRST exception it logs
 * the full stack once under the tag {@value #TAG}, switches the weather VISUALS off for the rest of the session, and tells
 * the player once; the weather itself (the server) continues. From then on {@link #disabled()} is true:
 * {@link AtmosphereView#ready()} is false, every {@link AtmosphereFacade} accessor answers its calm constant (rain 0, clear
 * sky, no wind, no storm sound) without calling {@link AtmosphereView}, {@link AtmosphereFacade#active} stays the plain
 * planet test (vanilla weather stays suppressed on a planet level and no legacy branch is reachable), the cloud source
 * selection answers "no source" ({@link CloudSources}), and every guarded call returns immediately without running. A
 * disconnect ({@link #reset()}) re-enables it for the next world.
 *
 * <p>Pure on purpose (no Minecraft types): the player message goes through {@link #setNotifier}, wired by
 * {@code PlanetClient}. Virtual machine errors (out of memory) are never swallowed.
 */
public final class ClientAtmosphereGuard {
    private ClientAtmosphereGuard() {}

    public static final String TAG = "[atmosphere-client-guard]";
    /** The one chat line the player sees. */
    public static final String PLAYER_MESSAGE =
            "Weather visuals hit an error and were switched off for this session; the weather itself continues (see logs/latest.log)";

    private static final Logger LOGGER = LoggerFactory.getLogger("realistic_worldgen");

    private static volatile boolean disabled;
    private static volatile int trips;
    private static volatile Throwable firstFailure;
    private static volatile Consumer<String> notifier = message -> {};

    /** Whether the atmosphere is switched off for this session (any thread; one volatile read). */
    public static boolean disabled() {
        return disabled;
    }

    /** How many exceptions were reported since the last {@link #reset()} (the first one disables, later ones only count). */
    public static int trips() {
        return trips;
    }

    /** The exception that disabled the atmosphere, or null. */
    public static Throwable firstFailure() {
        return firstFailure;
    }

    /** Where the one player message goes (the client wires chat); never null. */
    public static void setNotifier(Consumer<String> sink) {
        notifier = sink == null ? message -> {} : sink;
    }

    /** Re-enables the atmosphere (on disconnect, so the next world starts clean). */
    public static void reset() {
        disabled = false;
        trips = 0;
        firstFailure = null;
    }

    /** Runs {@code body} unless disabled; an exception trips the guard and is swallowed. */
    public static void run(String where, Runnable body) {
        if (disabled) return;
        try {
            body.run();
        } catch (Throwable t) {
            trip(where, t);
        }
    }

    /** Runs {@code body} unless disabled and returns its value; disabled or on an exception it returns {@code fallback}. */
    public static <T> T call(String where, Supplier<T> body, T fallback) {
        if (disabled) return fallback;
        try {
            return body.get();
        } catch (Throwable t) {
            trip(where, t);
            return fallback;
        }
    }

    /**
     * For a hand-written try/catch in a hot boundary (no lambda allocation): when the atmosphere was involved
     * ({@code involved}) it trips the guard, otherwise the exception belongs to someone else and is rethrown untouched.
     */
    public static void failure(boolean involved, String where, Throwable t) {
        if (!involved) throw ClientAtmosphereGuard.<RuntimeException>sneaky(t);
        trip(where, t);
    }

    /** Reports one exception: the first logs the stack, disables and tells the player; later ones only count. */
    public static void trip(String where, Throwable t) {
        if (t instanceof VirtualMachineError error) throw error;
        boolean first;
        synchronized (ClientAtmosphereGuard.class) {
            trips++;
            first = !disabled;
            if (first) {
                firstFailure = t;
                disabled = true;
            }
        }
        if (!first) return;
        LOGGER.error("{} {} failed; the weather visuals are switched off for this session", TAG, where, t);
        try {
            notifier.accept(PLAYER_MESSAGE);
        } catch (Throwable ignored) {
            // the message is a courtesy; the log has the stack
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> E sneaky(Throwable t) throws E {
        throw (E) t;
    }
}
