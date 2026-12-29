package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.planet.Noise;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Style B voxeliser (CLOUD-RENDERER.md 2.3, task CR13): turns {@link PuffyShapes} into hard-edged voxels, one voxel size per
 * 64-block tile, and decides which voxels are solid, which are translucent rims and which faces a GPU would draw.
 *
 * <ul>
 *   <li><b>Tiles.</b> Tiles are 64 blocks square in the caller's frame. A tile's voxel size is 2, 4, 8, 16 or 32 blocks by the
 *       distance from the camera to the tile's box (the candidate's distance steps at 300, 900, 2,400 and 6,000 blocks; the
 *       hysteresis and the Detail steps are the renderer's, CR15). Every size divides 64, so the voxel grid of one size lines up
 *       across tiles, and {@link #stateAt} needs no seams.</li>
 *   <li><b>Solid.</b> A voxel is solid when the largest shape SDF at its centre is positive. Each tile samples only the shapes
 *       whose boxes reach it, and a shape is skipped for a tile whose voxels are more than 40% of the shape's smallest size.</li>
 *   <li><b>Rim.</b> An outermost solid voxel above its shape's base, deeper than 0.85 voxel is not a rim. Other outermost voxels
 *       become translucent rims by a hashed chance, the shape's {@link PuffyShapes.Shape#fringeChance}: cumulus 55%, storm 45%,
 *       deck 25%, scud 60%.</li>
 *   <li><b>Face culling.</b> A face is culled only when the neighbour is in a tile of the same voxel size and is covering: solid
 *       against solid, or any non-empty voxel against a rim. Across a size boundary the neighbour counts as empty, so the face is
 *       kept and no crack opens.</li>
 * </ul>
 *
 * <p>Bounded. A shape's tiles are kept only within {@link #VIEW_RADIUS_TILES} of the camera, and counted in
 * {@link #clippedShapes} when clipped, so a huge deck cannot exhaust memory. A shape with a non-finite or huge box is
 * rejected and counted in {@link #rejectedShapes}. Nothing throws on a numeric range.
 *
 * <p>Pure: imports only {@code java.*} and the planet's noise. Single-threaded: it belongs to the cloud worker (CR10).
 */
public final class PuffyVoxeliser {
    /** Tile side in blocks. Every voxel size divides it. */
    public static final int TILE = 64;

    /** The voxel sizes, smallest (nearest) first. */
    public static final int[] SIZES = {2, 4, 8, 16, 32};

    /** Distances in blocks at which the voxel size steps up: below 300 is 2, below 900 is 4, and so on. */
    public static final double[] LOD_DIST = {300, 900, 2400, 6000};

    /** Voxel states. */
    public static final byte EMPTY = 0;
    public static final byte RIM = 1;
    public static final byte SOLID = 2;

    /** Shape tiles are kept only within this many tiles of the camera, on each axis (about 10 km). */
    public static final int VIEW_RADIUS_TILES = 160;

    /** Largest absolute coordinate accepted for a shape's box, in blocks. */
    static final double COORDINATE_MAX = 1e7;

    /** Tallest shape box accepted, in blocks. Taller boxes are rejected and counted, which bounds each tile's layer count. */
    public static final double MAX_SHAPE_HEIGHT = 2048;

    /** Most shapes one tile keeps. {@link Tile#owner} is a short, so a tile holds at most this many distinct owners. */
    public static final int MAX_TILE_SHAPES = Short.MAX_VALUE;

    /** Neighbour offsets: +X, -X, +Y, -Y, +Z, -Z. */
    public static final int[] DX = {1, -1, 0, 0, 0, 0};
    public static final int[] DY = {0, 0, 1, -1, 0, 0};
    public static final int[] DZ = {0, 0, 0, 0, 1, -1};

    /** One 64-block column of voxels at one voxel size. */
    public static final class Tile {
        public final int tx;
        public final int tz;
        final List<PuffyShapes.Shape> shapes = new ArrayList<>();
        double ymin = Double.POSITIVE_INFINITY;
        double ymax = Double.NEGATIVE_INFINITY;
        /** Voxel size in blocks, columns across the tile, and layers up, from the absolute Y {@link #firstY}. */
        public int size;
        public int columns;
        public int layers;
        public int firstY;
        float[] sdf;
        short[] owner;
        byte[] state;

        Tile(int tx, int tz) {
            this.tx = tx;
            this.tz = tz;
        }

        int idx(int i, int j, int k) {
            return (j * columns + k) * columns + i;
        }

        /** State of voxel (i, j, k) of this tile, with no bounds check beyond the array. */
        public byte state(int i, int j, int k) {
            return state[idx(i, j, k)];
        }

        /** Number of voxels in the tile's grid, empty or not. */
        public int capacity() {
            return state == null ? 0 : state.length;
        }
    }

    // The view clip bounds both axes. Allocate only occupied rows, so the millions of face and lighting
    // samples per build never box tile keys. Keep insertion order separate for deterministic packing.
    private static final int SPAN = 2 * VIEW_RADIUS_TILES + 1;
    private final Tile[][] rows = new Tile[SPAN][];
    private final List<Tile> tiles = new ArrayList<>();
    private final List<PuffyShapes.Shape> shapes;
    private final double camX, camY, camZ;
    private final int camTx, camTz;
    /** One voxel size for every tile ({@link #PuffyVoxeliser(List, double, double, double, int)}), or 0 for the distance table. */
    private final int fixedSize;

    /** Shapes with some tile outside the view radius (their tiles beyond it were not built). */
    public long clippedShapes;
    /** Shapes with a non-finite, huge or over-tall box, which were not built. */
    public long rejectedShapes;
    /** Shape-to-tile links dropped because the tile already held {@link #MAX_TILE_SHAPES} shapes. */
    public long cappedTileShapes;
    /** Solid and rim voxels, by kind. */
    public long solidVoxels;
    public long rimVoxels;
    /** Per size index: tiles, voxels that are solid or rim, and faces (set by {@link #countFaces}). */
    public final long[] tilesPerSize = new long[SIZES.length];
    public final long[] voxelsPerSize = new long[SIZES.length];
    public final long[] facesPerSize = new long[SIZES.length];

    public PuffyVoxeliser(List<PuffyShapes.Shape> shapes, double camX, double camY, double camZ) {
        this(shapes, camX, camY, camZ, 0);
    }

    /**
     * A voxeliser whose every tile uses one voxel size, {@code fixedSize} (CR15: the renderer chooses one level per sky tile or
     * storm, with hysteresis, and meshes it as one grid). A size that is not one of {@link #SIZES} (0 included) falls back to
     * the distance table of {@link #sizeFor}. The camera still bounds the tiles kept ({@link #VIEW_RADIUS_TILES}).
     */
    public PuffyVoxeliser(List<PuffyShapes.Shape> shapes, double camX, double camY, double camZ, int fixedSize) {
        this.shapes = shapes;
        this.camX = finiteOr(camX, 0);
        this.camY = finiteOr(camY, 0);
        this.camZ = finiteOr(camZ, 0);
        this.camTx = floorTile(this.camX);
        this.camTz = floorTile(this.camZ);
        int fixed = 0;
        for (int v : SIZES) {
            if (v == fixedSize) {
                fixed = v;
            }
        }
        this.fixedSize = fixed;
    }

    /**
     * The number of voxels (empty or not) {@link #voxelise} would allocate for these shapes at one voxel size around the
     * camera tile ({@code camX, camZ}): every 64-block tile a shape box reaches, within {@link #VIEW_RADIUS_TILES}, times its
     * columns and layers. Rejected boxes count nothing. The renderer uses it to bound a build's memory before it starts (CR15).
     */
    public static long estimateVoxels(List<PuffyShapes.Shape> shapes, double camX, double camZ, int size) {
        int v = SIZES[sizeIndex(size)];
        int cx = floorTile(finiteOr(camX, 0)), cz = floorTile(finiteOr(camZ, 0));
        Map<Long, double[]> spans = new java.util.HashMap<>();
        for (PuffyShapes.Shape s : shapes) {
            if (s == null || !boxFinite(s)) {
                continue;
            }
            int tx0 = Math.max(floorTile(s.minX), cx - VIEW_RADIUS_TILES), tx1 = Math.min(floorTile(s.maxX), cx + VIEW_RADIUS_TILES);
            int tz0 = Math.max(floorTile(s.minZ), cz - VIEW_RADIUS_TILES), tz1 = Math.min(floorTile(s.maxZ), cz + VIEW_RADIUS_TILES);
            for (int tz = tz0; tz <= tz1; tz++) {
                for (int tx = tx0; tx <= tx1; tx++) {
                    double[] y = spans.computeIfAbsent(key(tx, tz), k -> new double[] {Double.POSITIVE_INFINITY,
                            Double.NEGATIVE_INFINITY});
                    y[0] = Math.min(y[0], s.minY);
                    y[1] = Math.max(y[1], s.maxY);
                }
            }
        }
        long columns = (long) (TILE / v) * (TILE / v), total = 0;
        for (double[] y : spans.values()) {
            double first = Math.floor(y[0] / v) * v;
            total += columns * ((long) Math.ceil((y[1] - first) / v) + 1);
        }
        return total;
    }

    /** The voxel size for a tile at {@code dist} blocks from the camera: the candidate's table. NaN is the farthest size. */
    public static int sizeFor(double dist) {
        if (Double.isNaN(dist)) {
            return SIZES[SIZES.length - 1];
        }
        for (int i = 0; i < LOD_DIST.length; i++) {
            if (dist < LOD_DIST[i]) {
                return SIZES[i];
            }
        }
        return SIZES[SIZES.length - 1];
    }

    /** Index of voxel size {@code v} in {@link #SIZES}, or the largest size for an unknown one. */
    public static int sizeIndex(int v) {
        for (int i = 0; i < SIZES.length; i++) {
            if (SIZES[i] == v) {
                return i;
            }
        }
        return SIZES.length - 1;
    }

    /** True when a voxel of state {@code st} draws its face toward a neighbour of state {@code ns}. */
    public static boolean emits(byte st, byte ns) {
        return st == SOLID ? ns != SOLID : ns == EMPTY;
    }

    static long key(int tx, int tz) {
        return ((long) tx << 32) ^ (tz & 0xffffffffL);
    }

    static int floorTile(double x) {
        return (int) Math.floor(x / TILE);
    }

    static double finiteOr(double v, double neutral) {
        return Double.isFinite(v) && Math.abs(v) <= COORDINATE_MAX ? v : neutral;
    }

    /** The tiles built by the last {@link #voxelise}. */
    public Collection<Tile> tiles() {
        return Collections.unmodifiableList(tiles);
    }

    /** The tile at tile indices (tx, tz), or null when no shape reached it. */
    public Tile tileAt(int tx, int tz) {
        int x = tx - camTx + VIEW_RADIUS_TILES;
        int z = tz - camTz + VIEW_RADIUS_TILES;
        if (x < 0 || x >= SPAN || z < 0 || z >= SPAN || rows[z] == null) {
            return null;
        }
        return rows[z][x];
    }

    // ---- voxelise -----------------------------------------------------------------------------------------------

    /** Builds every tile's voxel grid and rims from the shapes. Call once; it starts from an empty set of tiles. */
    public void voxelise() {
        tiles.clear();
        Arrays.fill(rows, null);
        clippedShapes = 0;
        rejectedShapes = 0;
        cappedTileShapes = 0;
        solidVoxels = 0;
        rimVoxels = 0;
        Arrays.fill(tilesPerSize, 0);
        Arrays.fill(voxelsPerSize, 0);
        Arrays.fill(facesPerSize, 0);
        for (PuffyShapes.Shape s : shapes) {
            addShape(s);
        }
        for (Tile t : tiles) {
            solidSamples(t);
        }
        for (Tile t : tiles) {
            markRims(t);
        }
        for (Tile t : tiles) {
            tally(t);
        }
    }

    private void addShape(PuffyShapes.Shape s) {
        if (!boxFinite(s)) {
            rejectedShapes++;
            return;
        }
        int tx0 = floorTile(s.minX), tx1 = floorTile(s.maxX);
        int tz0 = floorTile(s.minZ), tz1 = floorTile(s.maxZ);
        int loX = camTx - VIEW_RADIUS_TILES, hiX = camTx + VIEW_RADIUS_TILES;
        int loZ = camTz - VIEW_RADIUS_TILES, hiZ = camTz + VIEW_RADIUS_TILES;
        if (tx0 < loX || tx1 > hiX || tz0 < loZ || tz1 > hiZ) {
            clippedShapes++;
        }
        tx0 = Math.max(tx0, loX);
        tx1 = Math.min(tx1, hiX);
        tz0 = Math.max(tz0, loZ);
        tz1 = Math.min(tz1, hiZ);
        if (tx0 > tx1 || tz0 > tz1) {
            return;
        }
        for (int tz = tz0; tz <= tz1; tz++) {
            int z = tz - loZ;
            if (rows[z] == null) {
                rows[z] = new Tile[SPAN];
            }
            for (int tx = tx0; tx <= tx1; tx++) {
                Tile t = rows[z][tx - loX];
                if (t == null) {
                    t = new Tile(tx, tz);
                    rows[z][tx - loX] = t;
                    tiles.add(t);
                }
                if (t.shapes.size() >= MAX_TILE_SHAPES) {
                    cappedTileShapes++;
                    continue;
                }
                t.shapes.add(s);
                t.ymin = Math.min(t.ymin, s.minY);
                t.ymax = Math.max(t.ymax, s.maxY);
            }
        }
    }

    private static boolean boxFinite(PuffyShapes.Shape s) {
        double[] v = {s.minX, s.maxX, s.minY, s.maxY, s.minZ, s.maxZ, s.baseY};
        for (double d : v) {
            if (!Double.isFinite(d) || Math.abs(d) > COORDINATE_MAX) {
                return false;
            }
        }
        return s.maxX >= s.minX && s.maxZ >= s.minZ && s.maxY >= s.minY && s.maxY - s.minY <= MAX_SHAPE_HEIGHT;
    }

    /** Sizes the tile and samples the solid voxels: the largest shape SDF at each voxel centre, positive is solid. */
    private void solidSamples(Tile t) {
        double x0 = t.tx * (double) TILE, z0 = t.tz * (double) TILE;
        double dx = Math.max(0, Math.max(x0 - camX, camX - (x0 + TILE)));
        double dz = Math.max(0, Math.max(z0 - camZ, camZ - (z0 + TILE)));
        double dy = Math.max(0, Math.max(t.ymin - camY, camY - t.ymax));
        t.size = fixedSize > 0 ? fixedSize : sizeFor(Math.sqrt(dx * dx + dy * dy + dz * dz));
        t.columns = TILE / t.size;
        t.firstY = (int) Math.floor(t.ymin / t.size) * t.size;
        t.layers = (int) Math.ceil((t.ymax - t.firstY) / t.size) + 1;
        int count = t.columns * t.columns * t.layers;
        t.sdf = new float[count];
        t.owner = new short[count];
        t.state = new byte[count];
        Arrays.fill(t.sdf, -1e9f);
        int n = t.columns;
        int v = t.size;
        for (int si = 0; si < t.shapes.size(); si++) {
            PuffyShapes.Shape s = t.shapes.get(si);
            if (v > 0.4 * s.feature) {
                continue;
            }
            s.window(x0, x0 + TILE, z0, z0 + TILE);
            int i0 = clampI((int) Math.floor((s.minX - x0) / v), n), i1 = clampI((int) Math.ceil((s.maxX - x0) / v), n);
            int k0 = clampI((int) Math.floor((s.minZ - z0) / v), n), k1 = clampI((int) Math.ceil((s.maxZ - z0) / v), n);
            int j0 = Math.max(0, (int) Math.floor((s.minY - t.firstY) / v));
            int j1 = Math.min(t.layers, (int) Math.ceil((s.maxY - t.firstY) / v) + 1);
            if (s instanceof PuffyShapes.Deck deck) {
                // Pillow relief depends only on X/Z. Keep the same fine noise at every voxel
                // and the same shape order when decks overlap each other or scud.
                int stride = n * n;
                for (int k = k0; k < k1; k++) {
                    double z = z0 + (k + 0.5) * v;
                    for (int i = i0; i < i1; i++) {
                        double x = x0 + (i + 0.5) * v;
                        double base = deck.baseAt(x, z);
                        double top = deck.topAt(x, z, base);
                        int id = t.idx(i, j0, k);
                        for (int j = j0; j < j1; j++, id += stride) {
                            double y = t.firstY + (j + 0.5) * v;
                            double d = deck.distance(x, y, z, base, top);
                            if (d > t.sdf[id]) {
                                t.sdf[id] = (float) d;
                                t.owner[id] = (short) si;
                            }
                        }
                    }
                }
                s.clearWindow();
                continue;
            }
            for (int j = j0; j < j1; j++) {
                double y = t.firstY + (j + 0.5) * v;
                for (int k = k0; k < k1; k++) {
                    double z = z0 + (k + 0.5) * v;
                    for (int i = i0; i < i1; i++) {
                        double x = x0 + (i + 0.5) * v;
                        double d = s.sdf(x, y, z);
                        int id = t.idx(i, j, k);
                        if (d > t.sdf[id]) {
                            t.sdf[id] = (float) d;
                            t.owner[id] = (short) si;
                        }
                    }
                }
            }
            s.clearWindow();
        }
        for (int id = 0; id < count; id++) {
            if (t.sdf[id] > 0) {
                t.state[id] = SOLID;
            }
        }
    }

    /** Outermost solid voxels above their shape's base become translucent rims by the shape's hashed chance. */
    private void markRims(Tile t) {
        int v = t.size;
        double x0 = t.tx * (double) TILE, z0 = t.tz * (double) TILE;
        for (int j = 0; j < t.layers; j++) {
            for (int k = 0; k < t.columns; k++) {
                for (int i = 0; i < t.columns; i++) {
                    int id = t.idx(i, j, k);
                    if (t.state[id] != SOLID) {
                        continue;
                    }
                    PuffyShapes.Shape s = t.shapes.get(t.owner[id]);
                    double yb = t.firstY + j * v;
                    if (yb < s.baseY + v || t.sdf[id] > 0.85 * v) {
                        continue;
                    }
                    double x = x0 + (i + 0.5) * v, z = z0 + (k + 0.5) * v;
                    double y = yb + 0.5 * v;
                    boolean outer = false;
                    for (int f = 0; f < 6 && !outer; f++) {
                        outer = rawFilled(x + DX[f] * v, y + DY[f] * v, z + DZ[f] * v, v) == EMPTY;
                    }
                    if (!outer) {
                        continue;
                    }
                    double h = Noise.unit(Noise.mix(Double.doubleToLongBits(x * 7.1 + y * 131.3 + z * 0.37)));
                    if (h < s.fringeChance) {
                        t.state[id] = RIM;
                    }
                }
            }
        }
    }

    private void tally(Tile t) {
        int si = sizeIndex(t.size);
        tilesPerSize[si]++;
        for (byte st : t.state) {
            if (st == SOLID) {
                solidVoxels++;
                voxelsPerSize[si]++;
            } else if (st == RIM) {
                rimVoxels++;
                voxelsPerSize[si]++;
            }
        }
    }

    private static int clampI(int v, int n) {
        return Math.max(0, Math.min(n, v));
    }

    // ---- queries ------------------------------------------------------------------------------------------------

    /** State at a point of the caller's frame, in the tile that owns it, or EMPTY. */
    public byte stateAt(double x, double y, double z) {
        if (!(Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z))) {
            return EMPTY;
        }
        Tile t = tileAt(floorTile(x), floorTile(z));
        if (t == null) {
            return EMPTY;
        }
        int i = (int) Math.floor((x - t.tx * TILE) / t.size);
        int k = (int) Math.floor((z - t.tz * TILE) / t.size);
        int j = (int) Math.floor((y - t.firstY) / t.size);
        if (j < 0 || j >= t.layers || i < 0 || i >= t.columns || k < 0 || k >= t.columns) {
            return EMPTY;
        }
        return t.state[t.idx(i, j, k)];
    }

    /**
     * Neighbour state for face culling: the voxel at (x, y, z) of voxel size {@code v}, looked up only in a tile of that same
     * size. A neighbour in a tile of another size counts as empty.
     */
    byte rawFilled(double x, double y, double z, int v) {
        Tile t = tileAt(floorTile(x), floorTile(z));
        if (t == null || t.size != v) {
            return EMPTY;
        }
        int i = (int) Math.floor((x - t.tx * TILE) / t.size);
        int k = (int) Math.floor((z - t.tz * TILE) / t.size);
        int j = (int) Math.floor((y - t.firstY) / t.size);
        if (j < 0 || j >= t.layers || i < 0 || i >= t.columns || k < 0 || k >= t.columns) {
            return EMPTY;
        }
        return t.state[t.idx(i, j, k)];
    }

    /**
     * Counts every face the voxels would draw, in all six directions with no camera culling, and stores the counts per size in
     * {@link #facesPerSize}. Returns the total. Call after {@link #voxelise}.
     */
    public long countFaces() {
        Arrays.fill(facesPerSize, 0);
        long total = 0;
        for (Tile t : tiles) {
            int si = sizeIndex(t.size);
            int v = t.size;
            double x0 = t.tx * (double) TILE, z0 = t.tz * (double) TILE;
            for (int j = 0; j < t.layers; j++) {
                for (int k = 0; k < t.columns; k++) {
                    for (int i = 0; i < t.columns; i++) {
                        byte st = t.state[t.idx(i, j, k)];
                        if (st == EMPTY) {
                            continue;
                        }
                        double x = x0 + (i + 0.5) * v, y = t.firstY + (j + 0.5) * v, z = z0 + (k + 0.5) * v;
                        for (int f = 0; f < 6; f++) {
                            byte ns = rawFilled(x + DX[f] * v, y + DY[f] * v, z + DZ[f] * v, v);
                            if (emits(st, ns)) {
                                facesPerSize[si]++;
                                total++;
                            }
                        }
                    }
                }
            }
        }
        return total;
    }
}
