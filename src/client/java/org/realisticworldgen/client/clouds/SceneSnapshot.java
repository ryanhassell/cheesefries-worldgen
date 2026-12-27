package org.realisticworldgen.client.clouds;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * An immutable copy of everything the cloud worker needs to build the tiles of one cycle (CLOUD-RENDERER.md 1.1, task
 * CR10). The render thread captures it from the {@link CloudSource} every 20 ticks, or on demand; the worker then builds
 * meshes or packs fields from it alone, so it never calls the source, never reads the level and never sees a value change
 * under it.
 *
 * <p><b>What it holds.</b>
 * <ul>
 *   <li>The view: camera, game tick, day time, the field and deck ranges, and each layer group's accumulated drift.</li>
 *   <li>The source's identity and interpolated tick, the rain at the camera and each group's steering wind there.</li>
 *   <li>The convective cells within the 26 km storm range ({@link CloudCell} is an immutable record).</li>
 *   <li>The heightmap snapshot ({@link GroundSnapshot}) for {@code groundY}.</li>
 *   <li>The layer columns of the tiles captured this cycle ({@link TileColumns}): a grid of {@link LayerStack} samples
 *       in the tile's cloud space, every {@link #NEAR_SPACING} blocks for tiles within {@link #NEAR_RANGE} of the camera
 *       and every {@link #FAR_SPACING} blocks beyond (design 1.2: one sample per 64-block column near, 256 far).</li>
 * </ul>
 *
 * <p><b>Cloud space.</b> A tile of group {@code g} lies in cloud space; world = cloud + drift of {@code g}. Its column
 * grid is sampled from the source at the world point of each node, with the ground snapshot's {@code groundY} there, so
 * two neighbouring tiles of a group agree on their shared edge.
 *
 * <p><b>Reading it back.</b> {@link #asSource} gives a {@link CloudSource} for one group that answers from the snapshot,
 * so the shared placement code ({@link CumulusField#collect}) runs on the worker unchanged. Between nodes the columns
 * interpolate bilinearly: covers and the fog top plainly, each slab's base and top weighted by the nodes where that slab
 * has cover (so a cloud's base never sags toward the ground at the edge of a cloudy area), and the low type and the
 * nimbus flag from the heaviest nodes with cover. Snow follows the local footprint.
 *
 * <p>Pure: no Minecraft types. Thread-safe once built (every field is final and every array private). Non-finite inputs
 * are replaced and counted ({@link #clampedInputs}), never thrown on.
 */
public final class SceneSnapshot {
    /** Column spacing of near tiles, in blocks. */
    public static final double NEAR_SPACING = 64;
    /** Column spacing of far tiles, in blocks. */
    public static final double FAR_SPACING = 256;
    /** Tiles whose nearest point is within this many blocks of the camera use the near spacing (style A's LOD 1 range). */
    public static final double NEAR_RANGE = 4400;
    /** Cells are captured within this many blocks of the camera. */
    public static final double STORM_RANGE = SkyTileGrid.STORM_RANGE;
    /** Sea level: the ground of a column whose captured values were not finite. */
    static final double SEA_Y = 63;

    private static final AtomicLong CLAMPED = new AtomicLong();

    /** One layer group's accumulated drift in blocks: world = cloud space + drift. */
    public record Drift(double x, double z) {
        public static final Drift ZERO = new Drift(0, 0);
    }

    /**
     * The render thread's view at capture time. {@code fieldRange} and {@code deckRange} are in blocks
     * ({@link SkyTileGrid#fieldRange}, {@link SkyTileGrid#deckRange}). A null drift is zero.
     */
    public record View(double camX, double camY, double camZ, long gameTick, double dayTime,
                       double fieldRange, double deckRange, Drift low, Drift mid, Drift high) {
        public View {
            low = low == null ? Drift.ZERO : low;
            mid = mid == null ? Drift.ZERO : mid;
            high = high == null ? Drift.ZERO : high;
        }

        /** The drift of a group (0 low, 1 mid, 2 high); out of range is clamped. */
        public Drift drift(int group) {
            return switch (Math.max(0, Math.min(2, group))) {
                case 0 -> low;
                case 1 -> mid;
                default -> high;
            };
        }
    }

    private final long sourceId, geometrySeed;
    private final double tick;
    private final boolean ready;
    private final View view;
    private final float cameraRain;
    private final double[] wind;
    private final List<CloudCell> cells;
    private final GroundSnapshot ground;
    private final Map<SkyTileGrid.TileKey, TileColumns> columns;
    private final AtomicLong misses = new AtomicLong();
    private final double wrapX, wrapZ;

    private SceneSnapshot(long sourceId, double tick, boolean ready, View view, float cameraRain, double[] wind,
                         List<CloudCell> cells, GroundSnapshot ground, Map<SkyTileGrid.TileKey, TileColumns> columns) {
        this(sourceId, tick, ready, view, cameraRain, wind, cells, ground, columns, 0, 0, sourceId);
    }

    private SceneSnapshot(long sourceId, double tick, boolean ready, View view, float cameraRain, double[] wind,
                         List<CloudCell> cells, GroundSnapshot ground, Map<SkyTileGrid.TileKey, TileColumns> columns,
                         double wrapX, double wrapZ, long geometrySeed) {
        this.wrapX = wrapX;
        this.wrapZ = wrapZ;
        this.sourceId = sourceId;
        this.geometrySeed = geometrySeed;
        this.tick = tick;
        this.ready = ready;
        this.view = view;
        this.cameraRain = cameraRain;
        this.wind = wind;
        this.cells = cells;
        this.ground = ground;
        this.columns = columns;
    }

    /**
     * Captures a snapshot on the render thread: the view, the source's state at the camera, the given cells (or, when
     * {@code cells} is null, the source's cells within {@link #STORM_RANGE}), and the columns of every listed tile.
     * Duplicate tiles are captured once. A null ground is {@link GroundSnapshot#EMPTY}.
     */
    public static SceneSnapshot capture(CloudSource source, View view, Collection<SkyTileGrid.TileKey> tiles,
                                        GroundSnapshot ground, List<CloudCell> cells) {
        return capture(source, view, tiles, List.of(), ground, cells);
    }

    /** As {@link #capture(CloudSource, View, Collection, GroundSnapshot, List)}, plus tiles whose columns were captured earlier in bands (a {@link TileColumns.Builder}); {@code view} should be theirs. */
    public static SceneSnapshot capture(CloudSource source, View view, Collection<SkyTileGrid.TileKey> tiles,
                                        Collection<TileColumns> built,
                                        GroundSnapshot ground, List<CloudCell> cells) {
        View v = sanitize(view);
        GroundSnapshot g = ground == null ? GroundSnapshot.EMPTY : ground;
        if (source == null) {
            CLAMPED.incrementAndGet();
            return new SceneSnapshot(0, 0, false, v, 0, new double[6], List.of(), g, Map.of());
        }
        double tick = finite(source.tick(), 0);
        float rain = clamp01(source.rainIntensity(v.camX(), v.camZ()));
        double[] wind = new double[6];
        double[] scratch = new double[2];
        for (int group = 0; group < 3; group++) {
            scratch[0] = 0;
            scratch[1] = 0;
            source.steeringWind(v.camX(), v.camZ(), group, scratch);
            wind[2 * group] = finite(scratch[0], 0);
            wind[2 * group + 1] = finite(scratch[1], 0);
        }
        List<CloudCell> cellList;
        if (cells == null) {
            ArrayList<CloudCell> fetched = new ArrayList<>();
            source.cells(v.camX(), v.camZ(), STORM_RANGE, fetched);
            cellList = fetched;
        } else {
            cellList = cells;
        }
        ArrayList<CloudCell> kept = new ArrayList<>(cellList.size());
        for (CloudCell c : cellList) {
            if (c != null) {
                kept.add(c);
            }
        }
        // Insertion order is the job order, so anything iterating tiles() is deterministic by construction.
        LinkedHashMap<SkyTileGrid.TileKey, TileColumns> map = new LinkedHashMap<>();
        for (TileColumns t : built) {
            map.put(t.key(), t);
        }
        if (tiles != null) {
            LayerStack stack = new LayerStack();
            for (SkyTileGrid.TileKey key : tiles) {
                if (key == null || map.containsKey(key)) {
                    continue;
                }
                map.put(key, TileColumns.capture(source, v, key, g, stack));
            }
        }
        double[] wrap = new double[2];
        boolean wrapped = source.wrapSides(wrap) && wrap[0] > 0 && wrap[1] > 0
                && Double.isFinite(wrap[0]) && Double.isFinite(wrap[1]);
        return new SceneSnapshot(source.sourceId(), tick, source.ready(), v, rain, wind,
                Collections.unmodifiableList(kept), g, Collections.unmodifiableMap(map),
                wrapped ? wrap[0] : 0, wrapped ? wrap[1] : 0, source.geometrySeed());
    }

    /** The planet's wrap period in x at capture (0: cloud space does not wrap), CLOUD-MAP.md 2.10. */
    public double wrapX() {
        return wrapX;
    }

    /** The planet's wrap period in z at capture (0: not wrapped). */
    public double wrapZ() {
        return wrapZ;
    }

    /** The source's id at capture. */
    public long sourceId() {
        return sourceId;
    }

    public long geometrySeed() { return geometrySeed; }

    /** The source's interpolated tick at capture. */
    public double tick() {
        return tick;
    }

    /** Whether the source had data at capture. */
    public boolean ready() {
        return ready;
    }

    /** The render thread's view at capture. */
    public View view() {
        return view;
    }

    /** The game tick of the capture. */
    public long gameTick() {
        return view.gameTick();
    }

    /** Rain intensity at the camera, 0 to 1. */
    public float cameraRain() {
        return cameraRain;
    }

    /** The steering wind of a group at the camera, in blocks per tick: index 0 east, 1 south. */
    public double wind(int group, int axis) {
        int g = Math.max(0, Math.min(2, group));
        return wind[2 * g + (axis == 0 ? 0 : 1)];
    }

    /** The convective cells within the storm range at capture. Unmodifiable. */
    public List<CloudCell> cells() {
        return cells;
    }

    /** The heightmap snapshot. */
    public GroundSnapshot ground() {
        return ground;
    }

    /** The ground under a world point, or NaN when unknown. */
    public double groundY(double x, double z) {
        return ground.groundY(x, z);
    }

    /** The tiles captured, in the order they were asked for (the job order). Unmodifiable. */
    public Set<SkyTileGrid.TileKey> tiles() {
        return columns.keySet();
    }

    /** The columns of a captured tile, or null. */
    public TileColumns columns(SkyTileGrid.TileKey key) {
        return key == null ? null : columns.get(key);
    }

    /**
     * The layers of one group's column at a world point, from the captured tile holding it. Returns false, and leaves
     * {@code out} untouched, when that tile was not captured.
     */
    public boolean layers(int group, double worldX, double worldZ, LayerStack out) {
        Drift d = view.drift(group);
        double cx = worldX - d.x();
        double cz = worldZ - d.z();
        TileColumns tile = columns.get(SkyTileGrid.tileOf(group, cx, cz));
        if (tile == null) {
            return false;
        }
        tile.sample(cx, cz, out);
        return true;
    }

    /** Lookups that fell outside every captured tile (see {@link #asSource}). */
    public long misses() {
        return misses.get();
    }

    /**
     * A read-only {@link CloudSource} over this snapshot for one layer group. {@code layers} answers from the captured
     * tile under the point (its {@code groundY} argument is ignored, since the capture already used the ground snapshot)
     * and, outside every captured tile, gives the clear stack over {@code groundY} and counts a {@link #misses miss}.
     * {@code cells} filters the captured cells; {@code steeringWind} is the group's wind at the camera; rain comes from
     * the tile's columns, or the camera's rain outside them. Thread-safe: it keeps no state.
     */
    public CloudSource asSource(int group) {
        int g = Math.max(0, Math.min(2, group));
        return new CloudSource() {
            @Override
            public long sourceId() {
                return sourceId;
            }

            @Override
            public long geometrySeed() { return geometrySeed; }

            @Override
            public double tick() {
                return tick;
            }

            @Override
            public boolean ready() {
                return ready;
            }

            @Override
            public void layers(double x, double z, double groundY, LayerStack out) {
                if (!SceneSnapshot.this.layers(g, x, z, out)) {
                    misses.incrementAndGet();
                    out.clear(groundY);
                }
            }

            @Override
            public void cells(double x, double z, double radius, List<CloudCell> out) {
                double r2 = radius * radius;
                for (CloudCell c : cells) {
                    double dx = c.x() - x;
                    double dz = c.z() - z;
                    if (dx * dx + dz * dz <= r2) {
                        out.add(c);
                    }
                }
            }

            @Override
            public void steeringWind(double x, double z, int layerGroup, double[] outXZ) {
                outXZ[0] = wind(layerGroup, 0);
                outXZ[1] = wind(layerGroup, 1);
            }

            @Override
            public float rainIntensity(double x, double z) {
                Drift d = view.drift(g);
                double cx = x - d.x();
                double cz = z - d.z();
                TileColumns tile = columns.get(SkyTileGrid.tileOf(g, cx, cz));
                return tile == null ? cameraRain : tile.rain(cx, cz);
            }
        };
    }

    /** Process-wide count of non-finite inputs replaced at capture. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    /** The column spacing for a tile whose nearest point is {@code distance} blocks from the camera. */
    public static double spacingFor(double distance) {
        return distance <= NEAR_RANGE ? NEAR_SPACING : FAR_SPACING;
    }

    /**
     * The layer columns of one tile: {@code nodes × nodes} samples at {@code spacing} blocks in the tile's cloud space,
     * from its west-north corner to its east-south corner inclusive. Immutable.
     */
    public static final class TileColumns {
        /** Floats per node: the ten slab values, the fog top and the rain. */
        static final int STRIDE = 12;
        private static final int LOW_BASE = 0, LOW_TOP = 1, LOW_COVER = 2, MID_BASE = 3, MID_TOP = 4, MID_COVER = 5,
                HIGH_BASE = 6, HIGH_TOP = 7, HIGH_COVER = 8, FOG_TOP = 9, RAIN = 10, GROUND = 11;

        private final SkyTileGrid.TileKey key;
        private final double originX;
        private final double originZ;
        private final double spacing;
        private final int nodes;
        private final float[] data;
        private final byte[] lowType;
        // Both flags share the old nimbostratus byte. Keep the liquid rain channel independent.
        private static final int NIMBUS = 1, SNOW = 2;
        private final byte[] deckFlags;

        private TileColumns(SkyTileGrid.TileKey key, double originX, double originZ, double spacing, int nodes,
                            float[] data, byte[] lowType, byte[] deckFlags) {
            this.key = key;
            this.originX = originX;
            this.originZ = originZ;
            this.spacing = spacing;
            this.nodes = nodes;
            this.data = data;
            this.lowType = lowType;
            this.deckFlags = deckFlags;
        }

        static TileColumns capture(CloudSource source, View view, SkyTileGrid.TileKey key, GroundSnapshot ground,
                                   LayerStack stack) {
            Builder b = new Builder(source, view, key, ground, stack);
            b.advance(Integer.MAX_VALUE);
            return b.finish();
        }

        /**
         * A tile's columns captured in bands of whole rows over several calls, so the render thread can spend a fraction of a
         * millisecond a frame on a near tile (169 nodes) instead of one stretch. Every call samples with the view the builder was
         * made with, so the result is the same as {@link #capture} with that view, whatever the number of calls.
         */
        public static final class Builder {
            private final CloudSource source;
            private final View view;
            private final SkyTileGrid.TileKey key;
            private final GroundSnapshot ground;
            private final LayerStack stack;
            private final Drift d;
            private final double spacing, ox, oz;
            private final int nodes;
            private final float[] data;
            private final byte[] types;
            private final byte[] flags;
            private int row;

            public Builder(CloudSource source, View view, SkyTileGrid.TileKey key, GroundSnapshot ground, LayerStack stack) {
                this.source = source;
                this.view = view;
                this.key = key;
                this.ground = ground;
                this.stack = stack;
                this.d = view.drift(key.group());
                double distance = SkyTileGrid.horizontalDistance(key, view.camX() - d.x(), view.camZ() - d.z());
                this.spacing = spacingFor(distance);
                this.nodes = (int) Math.round(SkyTileGrid.TILE / spacing) + 1;
                this.ox = key.tx() * (double) SkyTileGrid.TILE;
                this.oz = key.tz() * (double) SkyTileGrid.TILE;
                this.data = new float[nodes * nodes * STRIDE];
                this.types = new byte[nodes * nodes];
                this.flags = new byte[nodes * nodes];
            }

            /** The view this tile is sampled with. */
            public View view() {
                return view;
            }

            public SkyTileGrid.TileKey key() {
                return key;
            }

            public boolean done() {
                return row >= nodes;
            }

            /** Captures whole rows until at least {@code maxNodes} nodes are done (at least one row); returns the nodes captured. */
            public int advance(int maxNodes) {
                int done = 0;
                while (row < nodes && (done == 0 || done + nodes <= maxNodes)) {
                    captureRow(row++);
                    done += nodes;
                }
                return done;
            }

            public TileColumns finish() {
                if (!done()) {
                    throw new IllegalStateException("tile not complete: row " + row + " of " + nodes);
                }
                return new TileColumns(key, ox, oz, spacing, nodes, data, types, flags);
            }

            private void captureRow(int j) {
                for (int i = 0; i < nodes; i++) {
                    double wx = ox + i * spacing + d.x();
                    double wz = oz + j * spacing + d.z();
                    double gy = ground.groundY(wx, wz);
                    stack.clear(gy);
                    float rain = source.layersAndRain(wx, wz, gy, stack);
                    int n = j * nodes + i;
                    int b = n * STRIDE;
                    float floor = (float) (Double.isFinite(gy) ? gy : SEA_Y);
                    data[b + LOW_BASE] = height(stack.lowBaseY, floor);
                    data[b + LOW_TOP] = height(stack.lowTopY, floor);
                    data[b + LOW_COVER] = clamp01(stack.lowCover);
                    data[b + MID_BASE] = height(stack.midBaseY, floor);
                    data[b + MID_TOP] = height(stack.midTopY, floor);
                    data[b + MID_COVER] = clamp01(stack.midCover);
                    data[b + HIGH_BASE] = height(stack.highBaseY, floor);
                    data[b + HIGH_TOP] = height(stack.highTopY, floor);
                    data[b + HIGH_COVER] = clamp01(stack.highCover);
                    data[b + FOG_TOP] = height(stack.fogTopY, floor);
                    data[b + RAIN] = clamp01(rain);
                    data[b + GROUND] = (float) gy;
                    types[n] = stack.lowType;
                    flags[n] = (byte) ((stack.nimbostratus ? NIMBUS : 0) | (stack.snowing ? SNOW : 0));
                }
            }
        }

        public SkyTileGrid.TileKey key() {
            return key;
        }

        /** Spacing of the nodes in blocks. */
        public double spacing() {
            return spacing;
        }

        /** Nodes per side. */
        public int nodes() {
            return nodes;
        }

        /** Cloud-space X of node column 0. */
        public double originX() {
            return originX;
        }

        /** Cloud-space Z of node row 0. */
        public double originZ() {
            return originZ;
        }

        /** The ground the node at (i, j) was captured with, or NaN when it was unknown. */
        public double nodeGround(int i, int j) {
            return data[index(i, j) * STRIDE + GROUND];
        }

        /** Fills {@code out} with the node at (i, j) exactly as captured (sanitised). Indices are clamped. */
        public LayerStack node(int i, int j, LayerStack out) {
            int n = index(i, j);
            int b = n * STRIDE;
            out.lowType = lowType[n];
            out.lowBaseY = data[b + LOW_BASE];
            out.lowTopY = data[b + LOW_TOP];
            out.lowCover = data[b + LOW_COVER];
            out.midBaseY = data[b + MID_BASE];
            out.midTopY = data[b + MID_TOP];
            out.midCover = data[b + MID_COVER];
            out.highBaseY = data[b + HIGH_BASE];
            out.highTopY = data[b + HIGH_TOP];
            out.highCover = data[b + HIGH_COVER];
            out.fogTopY = data[b + FOG_TOP];
            flags(n, out);
            return out;
        }

        private void flags(int node, LayerStack out) {
            byte flags = deckFlags[node];
            out.nimbostratus = (flags & NIMBUS) != 0;
            out.snowing = (flags & SNOW) != 0;
        }

        private void flags(Weights w, LayerStack out) {
            out.nimbostratus = (deckFlags[heaviest(w, MID_COVER)] & NIMBUS) != 0;
            // Snow describes the local column, independent of which levels contain cloud.
            double snow = 0;
            for (int k = 0; k < 4; k++) {
                if ((deckFlags[w.n[k]] & SNOW) != 0) snow += w.w[k];
            }
            out.snowing = snow >= .5;
        }

        /** The rain intensity at a cloud-space point, bilinear. */
        public float rain(double cloudX, double cloudZ) {
            return rain(weights(cloudX, cloudZ, new Weights()));
        }

        private float rain(Weights w) {
            float r = 0;
            for (int k = 0; k < 4; k++) {
                r += (float) (w.w[k] * data[w.n[k] * STRIDE + RAIN]);
            }
            return clamp01(r);
        }

        /**
         * Fills {@code out} with the column at a cloud-space point (clamped to the tile). Covers and the fog top are
         * bilinear; each slab's base and top are bilinear over the nodes where that slab has cover (plain bilinear when
         * none has); the low type and the nimbostratus flag come from the heaviest node with low (mid) cover, or the
         * nearest node when none has.
         */
        public LayerStack sample(double cloudX, double cloudZ, LayerStack out) {
            Weights w = weights(cloudX, cloudZ, new Weights());
            low(w, out);
            mid(w, out);
            high(w, out);
            out.fogTopY = (float) blend(w, FOG_TOP);
            flags(w, out);
            return out;
        }

        private void low(Weights w, LayerStack out) {
            out.lowCover = (float) blend(w, LOW_COVER);
            out.lowBaseY = (float) slab(w, LOW_BASE, LOW_COVER);
            out.lowTopY = (float) slab(w, LOW_TOP, LOW_COVER);
            out.lowType = lowType[heaviest(w, LOW_COVER)];
        }

        private void mid(Weights w, LayerStack out) {
            out.midCover = (float) blend(w, MID_COVER);
            out.midBaseY = (float) slab(w, MID_BASE, MID_COVER);
            out.midTopY = (float) slab(w, MID_TOP, MID_COVER);
        }

        private void high(Weights w, LayerStack out) {
            out.highCover = (float) blend(w, HIGH_COVER);
            out.highBaseY = (float) slab(w, HIGH_BASE, HIGH_COVER);
            out.highTopY = (float) slab(w, HIGH_TOP, HIGH_COVER);
        }

        /** One per cloud-map target, never shared by readers of the immutable snapshot. */
        public static final class DeckSampler {
            private final Weights w = new Weights();

            /** Fills only the tile's layer and the shared deck flags. Returns rain at the same point. */
            public float sample(TileColumns tile, double x, double z, LayerStack out) {
                tile.weights(x, z, w);
                switch (tile.key.group()) {
                    case CloudSource.GROUP_LOW -> tile.low(w, out);
                    case CloudSource.GROUP_MID -> tile.mid(w, out);
                    default -> tile.high(w, out);
                }
                // A deep mid deck suppresses low stratus too, even when the low cover is unchanged.
                tile.flags(w, out);
                if (out.nimbostratus && tile.key.group() == CloudSource.GROUP_MID) {
                    out.lowType = tile.lowType[tile.heaviest(w, LOW_COVER)];
                    out.lowCover = (float) tile.blend(w, LOW_COVER);
                }
                return tile.rain(w);
            }
        }

        private int index(int i, int j) {
            int ci = Math.max(0, Math.min(nodes - 1, i));
            int cj = Math.max(0, Math.min(nodes - 1, j));
            return cj * nodes + ci;
        }

        /** The four nodes around a point and their bilinear weights. */
        private static final class Weights {
            final int[] n = new int[4];
            final double[] w = new double[4];
        }

        private Weights weights(double cloudX, double cloudZ, Weights out) {
            double fx = (finite(cloudX, originX) - originX) / spacing;
            double fz = (finite(cloudZ, originZ) - originZ) / spacing;
            fx = Math.max(0, Math.min(nodes - 1, fx));
            fz = Math.max(0, Math.min(nodes - 1, fz));
            int i0 = Math.min(nodes - 2, (int) Math.floor(fx));
            int j0 = Math.min(nodes - 2, (int) Math.floor(fz));
            double tx = fx - i0;
            double tz = fz - j0;
            int n00 = j0 * nodes + i0;
            out.n[0] = n00;
            out.n[1] = n00 + 1;
            out.n[2] = n00 + nodes;
            out.n[3] = n00 + nodes + 1;
            out.w[0] = (1 - tx) * (1 - tz);
            out.w[1] = tx * (1 - tz);
            out.w[2] = (1 - tx) * tz;
            out.w[3] = tx * tz;
            return out;
        }

        private double blend(Weights w, int field) {
            double v = 0;
            for (int k = 0; k < 4; k++) {
                v += w.w[k] * data[w.n[k] * STRIDE + field];
            }
            return v;
        }

        private double slab(Weights w, int field, int coverField) {
            double sum = 0;
            double weight = 0;
            for (int k = 0; k < 4; k++) {
                if (data[w.n[k] * STRIDE + coverField] > 0 && w.w[k] > 0) {
                    sum += w.w[k] * data[w.n[k] * STRIDE + field];
                    weight += w.w[k];
                }
            }
            return weight > 0 ? sum / weight : blend(w, field);
        }

        private int heaviest(Weights w, int coverField) {
            int best = -1;
            double bestWeight = -1;
            int nearest = w.n[0];
            double nearestWeight = -1;
            for (int k = 0; k < 4; k++) {
                if (w.w[k] > nearestWeight) {
                    nearestWeight = w.w[k];
                    nearest = w.n[k];
                }
                if (data[w.n[k] * STRIDE + coverField] > 0 && w.w[k] > 0 && w.w[k] > bestWeight) {
                    bestWeight = w.w[k];
                    best = w.n[k];
                }
            }
            return best >= 0 ? best : nearest;
        }
    }

    /** A snapshot of nothing: the (sanitised) view, no source data, no cells and no tiles. Calls no source. */
    public static SceneSnapshot empty(View view, GroundSnapshot ground) {
        return new SceneSnapshot(0, 0, false, sanitize(view), 0, new double[6], List.of(),
                ground == null ? GroundSnapshot.EMPTY : ground, Map.of());
    }

    /**
     * The view as a snapshot holds it: a non-finite camera, day time, range or drift is replaced (camera 0, sea level,
     * day time 6000, range 0, drift 0) and counted. A null view is the origin at noon.
     */
    public static View sanitize(View view) {
        if (view == null) {
            CLAMPED.incrementAndGet();
            return new View(0, 0, 0, 0, 6000, 0, 0, Drift.ZERO, Drift.ZERO, Drift.ZERO);
        }
        boolean ok = Double.isFinite(view.camX()) && Double.isFinite(view.camY()) && Double.isFinite(view.camZ())
                && Double.isFinite(view.dayTime()) && Double.isFinite(view.fieldRange()) && Double.isFinite(view.deckRange())
                && finite(view.low()) && finite(view.mid()) && finite(view.high());
        if (ok) {
            return view;
        }
        CLAMPED.incrementAndGet();
        return new View(finite(view.camX(), 0), finite(view.camY(), SEA_Y), finite(view.camZ(), 0), view.gameTick(),
                finite(view.dayTime(), 6000), finite(view.fieldRange(), 0), finite(view.deckRange(), 0),
                finiteDrift(view.low()), finiteDrift(view.mid()), finiteDrift(view.high()));
    }

    private static boolean finite(Drift d) {
        return Double.isFinite(d.x()) && Double.isFinite(d.z());
    }

    private static Drift finiteDrift(Drift d) {
        return finite(d) ? d : new Drift(finite(d.x(), 0), finite(d.z(), 0));
    }

    private static double finite(double v, double fallback) {
        return Double.isFinite(v) ? v : fallback;
    }

    private static float height(float v, float floor) {
        if (Float.isFinite(v)) {
            return v;
        }
        CLAMPED.incrementAndGet();
        return floor;
    }

    private static float clamp01(double v) {
        if (Double.isNaN(v)) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        return (float) Math.max(0, Math.min(1, v));
    }
}
