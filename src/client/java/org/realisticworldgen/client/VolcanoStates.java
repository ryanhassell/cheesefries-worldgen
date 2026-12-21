package org.realisticworldgen.client;

import org.realisticworldgen.fabric.VolcanoStatesPayload;

import java.util.List;

/**
 * VOLCANOES-V2 2.5, card VO-5b: the volcanoes near this client and their states, as the server last said (the eruption sky
 * show, the cooling-lava look and the warning sounds read it). The whole list is ONE immutable {@link Snapshot} behind a
 * volatile reference: the receiver replaces it, readers (the render thread, chunk-mesh threads of VO-30) take the reference once
 * and read it without a lock, and nothing ever mutates a published snapshot.
 */
public final class VolcanoStates {
    private VolcanoStates() {}

    /** An immutable list of entries for one dimension. */
    public record Snapshot(String dimension, List<VolcanoStatesPayload.Entry> entries) {
        public static final Snapshot EMPTY = new Snapshot("", List.of());
        public Snapshot {entries = List.copyOf(entries);}

        /** The entry of an edifice, or null. */
        public VolcanoStatesPayload.Entry byId(int id) {
            for(var e : entries) if(e.id() == id) return e;
            return null;
        }

        /** The entry whose summit is nearest (x, z) within {@code range} blocks, or null. A plain distance test is right on a
         *  WRAPPED planet because the server sends each summit as its nearest repeat to this player (re-sent once a second). */
        public VolcanoStatesPayload.Entry nearest(double x, double z, double range) {
            VolcanoStatesPayload.Entry best = null;
            double bd = range * range;
            for(var e : entries) {
                double dx = e.x() - x, dz = e.z() - z, d = dx * dx + dz * dz;
                if(d <= bd) {bd = d; best = e;}
            }
            return best;
        }
    }

    private static volatile Snapshot current = Snapshot.EMPTY;

    /** The snapshot now (never null). Safe from any thread. */
    public static Snapshot current() {return current;}

    /** The snapshot, but only when it is about this dimension (else EMPTY): a list from another dimension names nothing here. */
    public static Snapshot of(String dimension) {
        Snapshot s = current;
        return s.dimension().equals(dimension) ? s : Snapshot.EMPTY;
    }

    /** General notifications retain all arrivals, departures and state changes. */
    private static volatile java.util.function.Consumer<List<VolcanoStatesPayload.Entry>> onChange;
    private static volatile java.util.function.Consumer<List<VolcanoStatesPayload.Entry>> onVentChange;

    public static void setChangeListener(java.util.function.Consumer<List<VolcanoStatesPayload.Entry>> listener) {onChange = listener;}
    static void setVentListener(java.util.function.Consumer<List<VolcanoStatesPayload.Entry>> listener) {onVentChange = listener;}

    public static void receive(VolcanoStatesPayload.States packet) {
        var before = current;
        var after = new Snapshot(packet.dimension(), packet.entries());
        current = after;
        var vents = onVentChange;
        if(vents != null) {
            var changed = LavaLook.changedVents(before, after);
            if(!changed.isEmpty()) vents.accept(changed);
        }
        var listener = onChange;
        if(listener == null) return;
        var changed = LavaLook.changed(before, after);
        if(!changed.isEmpty()) listener.accept(changed);
    }

    public static void forget() {current = Snapshot.EMPTY;}
}
