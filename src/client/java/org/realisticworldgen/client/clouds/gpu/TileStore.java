package org.realisticworldgen.client.clouds.gpu;

import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The cached GPU meshes of the sky tiles (CLOUD-RENDERER.md 2.1): one vertex buffer per tile and part (body, rim), drawn
 * every frame without resending a vertex.
 *
 * <ul>
 *   <li>A finished tile is {@link #offer offered} from any thread; a newer offer for the same key replaces a pending
 *       one, so only the latest mesh of a tile is ever uploaded.</li>
 *   <li>{@link #drain} runs on the render thread with no render pass open (the {@code prepare} hook) and uploads
 *       pending tiles in arrival order until the frame's byte budget is spent: 1.5 MB on Detail Low, 3 MB on Medium and
 *       6 MB on High. The rest waits for the next frame, and the old mesh of a waiting tile keeps drawing. A single
 *       tile larger than the whole budget is uploaded alone, so nothing starves.</li>
 *   <li>A buffer is allocated with 25% head-room (at least 4 KiB) and rewritten in place while the new faces fit;
 *       otherwise it is closed and reallocated.</li>
 *   <li>A tile not {@link #markSeen seen} for {@value #UNSEEN_TICKS} ticks is freed by {@link #evictUnseen}, and
 *       {@link #clear} frees everything on a level or source change.</li>
 * </ul>
 *
 * <p>The GPU calls go through {@link Gpu}, so the bookkeeping is tested without a device. Numbers out of range are
 * clamped and counted; nothing here throws on a numeric range.
 *
 * @param <B> the buffer type ({@code GpuBuffer} in game)
 */
public final class TileStore<B> {
    /** Ticks a tile may go unseen before its buffers are freed. */
    public static final long UNSEEN_TICKS = 200;
    /** Smallest buffer allocated. */
    public static final long MIN_CAPACITY = 4096;
    /** Upload budgets per frame, in bytes. */
    public static final long BUDGET_LOW = 1_572_864;
    public static final long BUDGET_MEDIUM = 3_145_728;
    public static final long BUDGET_HIGH = 6_291_456;

    /** What the store needs from the device. Render thread only. */
    public interface Gpu<B> {
        /** A new vertex buffer of {@code capacity} bytes that can be rewritten (USAGE_VERTEX | USAGE_COPY_DST). */
        B create(String label, long capacity);

        /** Writes {@code length} bytes of {@code data} at the start of {@code buffer}. */
        void write(B buffer, byte[] data, int length);

        void close(B buffer);
    }

    public enum Part {BODY, RIM}

    /** One uploaded part: the buffer, its capacity and the faces it holds, with their direction ranges. */
    public static final class Mesh<B> {
        private B buffer;
        private long capacity;
        private int faces;
        private int[] start = new int[7];

        public B buffer() {
            return buffer;
        }

        public long capacity() {
            return capacity;
        }

        public int faces() {
            return faces;
        }

        /** First face of direction {@code d} (0..5); {@code d = 6} gives the face count. Out of range is clamped. */
        public int start(int d) {
            return start[Math.max(0, Math.min(6, d))];
        }
    }

    /** One tile on the GPU, with its placement from the latest uploaded {@link PackedTile}. */
    public static final class Entry<B> {
        private final long key;
        private final Mesh<B> body = new Mesh<>();
        private final Mesh<B> rim = new Mesh<>();
        private PackedTile placement;
        private long lastSeen;
        private int version;

        private Entry(long key) {
            this.key = key;
        }

        public long key() {
            return key;
        }

        public Mesh<B> mesh(Part part) {
            return part == Part.RIM ? rim : body;
        }

        public PackedTile placement() {
            return placement;
        }

        public long lastSeen() {
            return lastSeen;
        }

        /** Uploads of this tile so far. */
        public int version() {
            return version;
        }
    }

    private final Map<Long, PackedTile> pending = new LinkedHashMap<>();
    private final Map<Long, Entry<B>> tiles = new LinkedHashMap<>();
    private long writes, bytesWritten, allocations, reallocations, frees, overBudget;
    /** Touched from offering threads too. */
    private final AtomicLong clamped = new AtomicLong(), replacedPending = new AtomicLong();

    /** Queues a finished tile. Any thread. A null tile is ignored and counted. */
    public void offer(PackedTile tile) {
        if (tile == null) {
            clamped.incrementAndGet();
            return;
        }
        synchronized (pending) {
            if (pending.remove(tile.key()) != null) {
                replacedPending.incrementAndGet();
            }
            pending.put(tile.key(), tile);
        }
    }

    /** Tiles waiting for upload. */
    public int pending() {
        synchronized (pending) {
            return pending.size();
        }
    }

    /**
     * Uploads pending tiles in arrival order within {@code budgetBytes} (render thread, no pass open). A negative
     * budget counts as 0. Returns the number of tiles uploaded this call.
     */
    public int drain(Gpu<B> gpu, long budgetBytes, long tick) {
        long budget = budgetBytes;
        if (budget < 0) {
            clamped.incrementAndGet();
            budget = 0;
        }
        long spent = 0;
        int uploaded = 0;
        while (true) {
            PackedTile next;
            synchronized (pending) {
                Iterator<PackedTile> it = pending.values().iterator();
                if (!it.hasNext()) {
                    break;
                }
                next = it.next();
                long size = (long) next.body().byteLength() + next.rim().byteLength();
                if (spent + size > budget) {
                    if (uploaded > 0) {
                        break;
                    }
                    overBudget++;
                }
                it.remove();
                spent += size;
            }
            upload(gpu, next, tick);
            uploaded++;
        }
        return uploaded;
    }

    private void upload(Gpu<B> gpu, PackedTile tile, long tick) {
        Entry<B> entry = tiles.computeIfAbsent(tile.key(), Entry::new);
        boolean complete = false;
        try {
            write(gpu, entry.body, tile.body(), "rwg cloud tile body " + tile.key());
            write(gpu, entry.rim, tile.rim(), "rwg cloud tile rim " + tile.key());
            complete = true;
        } finally {
            if (!complete) {
                // Never pair the old placement with an unwritten buffer or a half-updated shell.
                // A worker may already have queued a newer offer for this key. Leave it pending.
                tiles.remove(tile.key());
                close(gpu, entry);
            }
        }
        entry.placement = tile;
        entry.lastSeen = tick;
        entry.version++;
    }

    private void write(Gpu<B> gpu, Mesh<B> mesh, PackedTile.Faces faces, String label) {
        int length = faces.byteLength();
        if (length == 0) {
            // An empty part keeps its buffer for the next rebuild but draws nothing.
            mesh.faces = 0;
            mesh.start = new int[7];
            return;
        }
        if (mesh.buffer == null || mesh.capacity < length) {
            if (mesh.buffer != null) {
                B previous = mesh.buffer;
                mesh.buffer = null;
                gpu.close(previous);
                frees++;
                reallocations++;
            }
            long capacity = capacityFor(length);
            mesh.buffer = gpu.create(label, capacity);
            mesh.capacity = capacity;
            allocations++;
        }
        gpu.write(mesh.buffer, faces.bytes(), length);
        writes++;
        bytesWritten += length;
        mesh.faces = faces.faces();
        mesh.start = faces.start().clone();
    }

    /** The tile, or null when it has never been uploaded or was freed. */
    public Entry<B> get(long key) {
        return tiles.get(key);
    }

    /** Uploaded tiles, in first-upload order. The list is a snapshot. */
    public List<Entry<B>> entries() {
        return new ArrayList<>(tiles.values());
    }

    /** Marks a tile as drawn (or wanted) at {@code tick}. */
    public void markSeen(long key, long tick) {
        Entry<B> entry = tiles.get(key);
        if (entry != null) {
            entry.lastSeen = Math.max(entry.lastSeen, tick);
        }
    }

    /**
     * Frees every tile unseen for more than {@value #UNSEEN_TICKS} ticks. A tile seen "in the future" (the clock went
     * back, as on a level change) is treated as seen now and counted. Returns the number freed.
     */
    public int evictUnseen(Gpu<B> gpu, long tick) {
        int freed = 0;
        Iterator<Entry<B>> it = tiles.values().iterator();
        while (it.hasNext()) {
            Entry<B> entry = it.next();
            if (entry.lastSeen > tick) {
                clamped.incrementAndGet();
                entry.lastSeen = tick;
                continue;
            }
            if (tick - entry.lastSeen > UNSEEN_TICKS) {
                close(gpu, entry);
                it.remove();
                freed++;
            }
        }
        return freed;
    }

    /**
     * Frees one tile's buffers now and forgets its pending upload, if any (render thread, no pass open): the end of a
     * dissolve, or a tile that became empty (CR12). Returns whether anything was held for the key.
     */
    public boolean release(Gpu<B> gpu, long key) {
        boolean had;
        synchronized (pending) {
            had = pending.remove(key) != null;
        }
        Entry<B> entry = tiles.remove(key);
        if (entry != null) {
            close(gpu, entry);
            had = true;
        }
        return had;
    }

    /**
     * The frame's housekeeping while nothing draws from the store (render thread, no pass open): pending uploads are
     * forgotten without being uploaded, since no one will draw them, and tiles unseen for more than
     * {@value #UNSEEN_TICKS} ticks are freed as in {@link #evictUnseen}. This is how a style switched off mid-session
     * gives its abandoned meshes back (CR12). Returns the number of tiles freed.
     */
    public int idle(Gpu<B> gpu, long tick) {
        synchronized (pending) {
            pending.clear();
        }
        return evictUnseen(gpu, tick);
    }

    /** Frees every tile and forgets every pending upload (level or source change, teardown). */
    public void clear(Gpu<B> gpu) {
        for (Entry<B> entry : tiles.values()) {
            close(gpu, entry);
        }
        tiles.clear();
        synchronized (pending) {
            pending.clear();
        }
    }

    private void close(Gpu<B> gpu, Entry<B> entry) {
        for (Mesh<B> mesh : List.of(entry.body, entry.rim)) {
            if (mesh.buffer != null) {
                gpu.close(mesh.buffer);
                frees++;
                mesh.buffer = null;
                mesh.capacity = 0;
                mesh.faces = 0;
            }
        }
    }

    /** Buffer capacity for {@code bytes} of faces: 25% head-room, at least {@value #MIN_CAPACITY}. */
    public static long capacityFor(long bytes) {
        long b = Math.max(0, bytes);
        return Math.max(MIN_CAPACITY, b + b / 4);
    }

    /** The per-frame upload budget for a Cloud Detail setting (null counts as Medium). */
    public static long budgetBytes(CloudDetail detail) {
        if (detail == null) {
            return BUDGET_MEDIUM;
        }
        return switch (detail) {
            case LOW -> BUDGET_LOW;
            case MEDIUM -> BUDGET_MEDIUM;
            case HIGH -> BUDGET_HIGH;
        };
    }

    /** Buffer writes since construction (one per non-empty part of each uploaded tile). */
    public long writes() {
        return writes;
    }

    public long bytesWritten() {
        return bytesWritten;
    }

    public long allocations() {
        return allocations;
    }

    public long reallocations() {
        return reallocations;
    }

    public long frees() {
        return frees;
    }

    /** Frames that uploaded a single tile larger than the whole budget. */
    public long overBudgetUploads() {
        return overBudget;
    }

    /** Pending tiles replaced by a newer offer before upload. */
    public long replacedPending() {
        return replacedPending.get();
    }

    /** Inputs clamped or ignored (null tiles, negative budgets, clocks going back). */
    public long clamped() {
        return clamped.get();
    }

    /** Tiles on the GPU. */
    public int size() {
        return tiles.size();
    }
}
