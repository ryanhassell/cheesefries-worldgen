package org.realisticworldgen.client.season;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.fabric.season.SeasonFieldPackets;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.SeasonWindow;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The client's season field (SEASONS 4.1, 5.3, SN-7b): the last {@code season_field_v1} window, one immutable
 * {@link Snapshot} behind a volatile reference. The tints, the models and the remesh queue (SN-8, SN-9) read it from mesh worker
 * threads: {@link #sample} is a pure function of the snapshot and the position, so two meshes of one position agree.
 *
 * <p>A client with no window (just joined, a cube planet, effects off, another dimension) gets {@code null} samples and keeps
 * the vanilla looks. {@link Listener}s are told of every accepted window with the one it replaced (SN-8 queues the remesh).
 */
public final class SeasonClientField {
    /** An accepted window and the dimension it was sent for. */
    public record Snapshot(Identifier dimension, SeasonWindow window) {}

    /** Told on the client thread after a window is accepted; {@code old} is null for the first one. */
    public interface Listener {
        void windowChanged(Snapshot old, Snapshot now);
    }

    private static volatile Snapshot snapshot;
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private SeasonClientField() {}

    public static void addListener(Listener l) {
        LISTENERS.add(l);
    }

    /** Called by the receiver (and by tests). */
    public static void accept(SeasonFieldPackets.Payload payload) {
        var old = snapshot;
        var now = new Snapshot(payload.dimension(), payload.toWindow());
        snapshot = now;
        for (Listener l : LISTENERS) l.windowChanged(old, now);
    }

    /** Called on disconnect: the next world must not inherit this world's window. */
    public static void forget() {
        snapshot = null;
    }

    public static Snapshot snapshot() {
        return snapshot;
    }

    /** The window for a level's dimension, or null when none has arrived for it (so a stale window of another dimension is never read). */
    public static SeasonWindow windowFor(Identifier dimension) {
        var s = snapshot;
        return s != null && s.dimension().equals(dimension) ? s.window() : null;
    }

    // A leaf model and its tint ask for the same blend during emission. Keep one
    // result per worker, including null over ocean. Never retain a mutable block
    // cursor, a level or a discarded packet window on a long-lived mesh thread.
    private static final ThreadLocal<LastSample> LAST = ThreadLocal.withInitial(LastSample::new);

    private static final class LastSample {
        private WeakReference<SeasonWindow> window;
        private int x, y, z;
        private SeasonLocal.Local local;

        SeasonLocal.Local at(SeasonWindow w, int bx, int by, int bz) {
            boolean same = window != null && window.refersTo(w);
            if (same && x == bx && y == by && z == bz) return local;
            var value = w.sample(bx + 0.5, by, bz + 0.5);
            if (!same) window = new WeakReference<>(w);
            x = bx;
            y = by;
            z = bz;
            return local = value;
        }
    }

    /** The blended display input at a block of the given dimension, or null (vanilla look). */
    public static SeasonLocal.Local sample(Identifier dimension, BlockPos pos) {
        var w = windowFor(dimension);
        return w == null ? null : LAST.get().at(w, pos.getX(), pos.getY(), pos.getZ());
    }
}
