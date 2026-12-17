package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Save acknowledgement of one level's ledger consumers (PHASE3-TASKS section 1, "Retention"; advisor edit 7).
 *
 * <p>A consumer may only tell the ledger "I have saved through tick T" when a world save has really written its own
 * state with a cursor past T. The saved-data files are not written atomically together and a non-flushing autosave
 * writes asynchronously, so the save that has just returned is not yet proof. The rule is therefore: acknowledge only the
 * cursor encoded by the PREVIOUS COMPLETED save, never the current in-memory state and not even the save that just
 * finished.
 *
 * <pre>
 *   beforeSave(N)  the consumers' in-memory cursors are captured: this is what save N encodes
 *   afterSave(N)   save N has returned: acknowledge the capture of save N-1 (if it completed), then keep N's
 * </pre>
 *
 * A {@code beforeSave} without its {@code afterSave} (a failed or interrupted save) leaves nothing completed: the next
 * {@code beforeSave} simply replaces the capture. An {@code afterSave} without a capture does nothing. Cursors never go
 * back: a consumer is acknowledged only when its completed cursor is past what it was acknowledged through. Pure; the
 * server thread owns it.
 */
public final class HydrologySaveAck {
    /** One acknowledgement to send to the ledger. */
    public record Ack(String consumer, long throughTick) {}

    private Map<String, Long> capturing;
    private Map<String, Long> previousCompleted = Map.of();
    private final Map<String, Long> acknowledged = new HashMap<>();
    private long completedSaves;

    /** A save is starting: capture what it will encode. */
    public void beforeSave(Map<String, Long> cursors) {
        capturing = cursors == null ? Map.of() : Map.copyOf(cursors);
    }

    /** The save returned: the acknowledgements due now (the previous completed save's cursors). */
    public List<Ack> afterSave() {
        if (capturing == null) return List.of();
        List<Ack> due = new ArrayList<>();
        for (Map.Entry<String, Long> e : previousCompleted.entrySet()) {
            long through = e.getValue();
            Long done = acknowledged.get(e.getKey());
            if (through > 0 && (done == null || through > done)) {
                due.add(new Ack(e.getKey(), through));
                acknowledged.put(e.getKey(), through);
            }
        }
        previousCompleted = capturing;
        capturing = null;
        completedSaves++;
        due.sort((a, b) -> a.consumer().compareTo(b.consumer()));
        return due;
    }

    /** Saves that have completed since this tracker was made. */
    public long completedSaves() {
        return completedSaves;
    }

    /** What the previous completed save encoded (empty before the first completed save). */
    public Map<String, Long> previousCompleted() {
        return previousCompleted;
    }

    /** The cursor a consumer was last acknowledged through, or -1. */
    public long acknowledgedThrough(String consumer) {
        Long v = acknowledged.get(consumer);
        return v == null ? -1 : v;
    }
}
