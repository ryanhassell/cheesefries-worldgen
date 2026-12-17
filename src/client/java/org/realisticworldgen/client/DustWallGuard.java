package org.realisticworldgen.client;

import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The dust wall's crash guard. The wall's post-cloud route runs inside (or between) the game's render passes, where one wrong
 * call (a texture load, a buffer create, a second pass) throws and, unguarded, takes the client down. Every call the cloud hooks make
 * into {@link DustWallRenderer} goes through {@link #run}: on the FIRST Throwable it logs the stack once under {@value #TAG},
 * latches the post-cloud route off for the session ({@link #postCloudOff()}), and posts at most one client chat notice; from then on
 * the wall is drawn by the feature route (a translucent feature that writes no depth), which uses only the game's own submit path.
 * Virtual machine errors are never swallowed. Pure (no Minecraft types) so it is unit-tested; the chat line goes through
 * {@link #setNotifier}.
 */
public final class DustWallGuard {
    private DustWallGuard() {}

    public static final String TAG = "[dust-wall-guard]";
    public static final String PLAYER_MESSAGE =
            "The sandstorm wall hit a draw error and uses its simple route for this session (see logs/latest.log)";
    private static final Logger LOGGER = LoggerFactory.getLogger("realistic_worldgen");

    private static volatile boolean off;
    private static volatile int trips;
    private static volatile Throwable first;
    private static volatile Consumer<String> notifier = m -> {};

    /** True once the post-cloud route has failed: the wall then draws by the feature route only. */
    public static boolean postCloudOff() {return off;}

    public static int trips() {return trips;}

    public static Throwable firstFailure() {return first;}

    public static void setNotifier(Consumer<String> sink) {notifier = sink == null ? m -> {} : sink;}

    /** The route for this frame: true when the wall should be uploaded and drawn from the cloud hook. {@code cloudHookDraws} is whether a cloud hook draws this frame. */
    public static boolean useAfterClouds(boolean cloudHookDraws) {return cloudHookDraws && !off;}

    /** Runs {@code body}; a Throwable trips the latch and is swallowed (never rethrown into the game's render loop). */
    public static void run(String where, Runnable body) {
        try {
            body.run();
        } catch (Throwable t) {
            trip(where, t);
        }
    }

    /** Reports one failure: the first logs the stack, latches the route off and tells the player; later ones only count. */
    public static void trip(String where, Throwable t) {
        if (t instanceof VirtualMachineError error) throw error;
        boolean firstTime;
        synchronized (DustWallGuard.class) {
            trips++;
            firstTime = !off;
            if (firstTime) {first = t; off = true;}
        }
        if (!firstTime) return;
        LOGGER.error("{} {} failed; the wall's post-cloud route is off for this session, the feature route draws it", TAG, where, t);
        try {
            notifier.accept(PLAYER_MESSAGE);
        } catch (Throwable ignored) {
            // the chat line is a courtesy; the log has the stack
        }
    }

    public static final String WALL_MESSAGE =
            "The sandstorm wall hit a draw error and is switched off for this session (see logs/latest.log)";
    private static volatile boolean wallOff;
    private static volatile Throwable wallFirst;

    /** True once the whole wall (build, ground read, buffers, fallback) has thrown: it is then not drawn again this session. */
    public static boolean wallOff() {return wallOff;}

    public static Throwable wallFirstFailure() {return wallFirst;}

    /**
     * Runs the wall's whole per-frame submit. Anything it throws (a chunk read, the geometry build, a buffer close, the feature route)
     * is logged once with its stack, latches the WHOLE wall off for the session and posts one chat line; it never reaches the level renderer.
     */
    public static void runWall(String where, Runnable body) {
        if (wallOff) return;
        try {
            body.run();
        } catch (Throwable t) {
            if (t instanceof VirtualMachineError error) throw error;
            boolean firstTime;
            synchronized (DustWallGuard.class) {
                firstTime = !wallOff;
                if (firstTime) {wallFirst = t; wallOff = true;}
            }
            if (!firstTime) return;
            LOGGER.error("{} {} failed; the dust wall is off for this session", TAG, where, t);
            try {
                notifier.accept(WALL_MESSAGE);
            } catch (Throwable ignored) {
                // courtesy only
            }
        }
    }

    /** Tests only. */
    static void resetForTest() {off = false; trips = 0; first = null; wallOff = false; wallFirst = null; notifier = m -> {};}
}
