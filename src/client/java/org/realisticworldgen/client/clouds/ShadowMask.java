package org.realisticworldgen.client.clouds;

import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The shared shadow and sun-ray mask (CLOUD-RENDERER.md 1.8, task CR8): a 128 by 128 grid of 8-block cells over
 * 1,024 by 1,024 blocks around the camera, built from the envelopes at true scale. It is the one answer to "is there
 * cloud here, and how thick" for the ground shadows ({@code StormShadowRenderer}), the sun shafts ({@code CloudRays}) and
 * the halo ({@code IceHalo}), so every player, whatever style they draw, sees the same shadow edges.
 *
 * <p><b>What a cell stores.</b> Two bands: one for the fair envelopes (cumulus and decks) and one for storms. Each band
 * holds its lowest base, its highest top and its optical depth {@code τ}, so the storm flag of a cell is
 * {@code stormTau > 0}. {@code τ} is the vertical integral of {@code cover · κ} over the envelope's thickness: κ is
 * {@link #KAPPA_CUMULUS} (0.11 per block, times the growth weight), {@link #KAPPA_DECK} (0.012, times the slab cover) or
 * {@link #KAPPA_STORM} (0.010, from the base to the dome top). Contributions to one band add their optical depths and widen
 * its base and top.
 *
 * <p><b>Ray integral.</b> A sun ray from a receiver is sampled every {@link #STEP} blocks of height. At each sample the
 * horizontal throw is the sun's horizontal vector times {@code min(MAX_THROW, dh / sunY)}, the same form as the Wave-1
 * ground shadows, and the cell under it is read. A sample inside a band adds that band's density
 * {@code τ / thickness} times the slant path of one step, {@code STEP / sunY}. So a full vertical crossing at the zenith
 * gives the cell's {@code τ}, and a low sun lengthens the path. {@link #shade} returns {@code 1 − e^(−τ)} with no cap:
 * consumers apply their own cap and their own rain share.
 *
 * <p><b>Approximation.</b> A band is the union of the envelopes in its cell, so two layers in one cell share one density.
 * That is exact for one envelope per cell, the common case, and an underestimate when a thin cloud sits under a deck.
 *
 * <p><b>True scale.</b> Every value is the envelope's own height and width. The far-storm display factor {@code E} (1.5)
 * never enters, so a storm's shadow and its gameplay read are the same at any distance.
 *
 * <p><b>Window and cadence.</b> The window is centred on the camera and snapped to the 8-block grid, so a world point has
 * the same cell whatever the camera's position. Points outside the window read as clear, so every query reaches no
 * further than {@link #HALF_SPAN}. The caller rebuilds when {@link #due} says so, every {@link #REBUILD_TICKS} ticks.
 *
 * <p>Pure: it imports only the planet's atmosphere package and this package, so focused tests run without Minecraft.
 * Clamped and counted, never thrown on: a NaN input is skipped and counted, and a NaN query reads as clear.
 */
public final class ShadowMask {
    /** Cells per side of the window (128). */
    public static final int SIDE = 128;
    /** Cell size in blocks (8). */
    public static final int CELL_BLOCKS = 8;
    /** Cell size as a double, for the arithmetic. */
    public static final double CELL = CELL_BLOCKS;
    /** Window side in blocks (1,024). */
    public static final double SPAN = SIDE * CELL;
    /** Half the window side: the reach of every query from the centre (512). */
    public static final double HALF_SPAN = SPAN / 2;
    /** Ticks between rebuilds (design 1.8: every 10 ticks). */
    public static final int REBUILD_TICKS = 10;
    /** Optical depth per block of cumulus, deck and storm (design 1.8). */
    public static final double KAPPA_CUMULUS = 0.11;
    public static final double KAPPA_DECK = 0.012;
    public static final double KAPPA_STORM = 0.010;
    /** Below this sun elevation (as the sine) no ground shadow is cast. Equal to {@code DistantStormCloudShadow.MIN_SUN}. */
    public static final double MIN_SUN = 0.14;
    /** Largest horizontal throw of a ground shadow, in blocks. Equal to {@code DistantStormCloudShadow.MAX_THROW}. */
    public static final double MAX_THROW = 320;
    /** Height in blocks between two samples of a sun ray. One cell. */
    public static final double STEP = CELL;
    /** Radius in blocks within which the source is asked for storm and fair cells. Covers the window's corners. */
    public static final double CELL_QUERY_RADIUS = 1600;

    /** Cells per deck column when a scene is sampled: one layer sample per 64 blocks. */
    private static final int COLUMN_CELLS = 8;
    /** Smallest thickness used in a density, so a flat band never divides by zero. */
    private static final double MIN_THICKNESS = 1.0;
    private static final int CELLS = SIDE * SIDE;

    /** Lowest base, highest top and optical depth of the fair band, per cell; {@code fairTau > 0} means present. */
    private final float[] fairBase = new float[CELLS];
    private final float[] fairTop = new float[CELLS];
    private final float[] fairTau = new float[CELLS];
    /** The same for the storm band. */
    private final float[] stormBase = new float[CELLS];
    private final float[] stormTop = new float[CELLS];
    private final float[] stormTau = new float[CELLS];

    /** Reused between rebuilds, so a rebuild allocates nothing but what the source returns. */
    private final List<CumulusInstance> instances = new ArrayList<>();
    private final List<CloudCell> cells = new ArrayList<>();
    private final LayerStack stack = new LayerStack();

    /** World cell index of window column 0 and row 0 (the window's lower corner, in 8-block cells). */
    private long originX;
    private long originZ;
    private int clamped;

    /** A point where a sight line met cloud: its world position, the height of the band it entered. */
    public record Hit(double x, double y, double z) {}

    /**
     * True when a rebuild is due: never built, the clock went back, or {@link #REBUILD_TICKS} ticks have passed since
     * {@code builtAt}. Pass {@link Long#MIN_VALUE} as {@code builtAt} for a mask never built.
     */
    public static boolean due(long builtAt, long now) {
        return builtAt == Long.MIN_VALUE || now < builtAt || now - builtAt >= REBUILD_TICKS;
    }

    /** Inputs skipped or clamped since this mask was made. Zero for well-formed inputs. */
    public int clamped() {
        return clamped;
    }

    /**
     * Empties the mask and centres its window on (centreX, centreZ), snapped to the 8-block grid. A non-finite centre keeps
     * the old window, is counted, and still empties the mask.
     */
    public void clear(double centreX, double centreZ) {
        if (Double.isFinite(centreX) && Double.isFinite(centreZ)) {
            originX = Math.floorDiv((long) Math.floor(centreX), (long) CELL_BLOCKS) - SIDE / 2;
            originZ = Math.floorDiv((long) Math.floor(centreZ), (long) CELL_BLOCKS) - SIDE / 2;
        } else {
            clamped++;
        }
        Arrays.fill(fairBase, 0f);
        Arrays.fill(fairTop, 0f);
        Arrays.fill(fairTau, 0f);
        Arrays.fill(stormBase, 0f);
        Arrays.fill(stormTop, 0f);
        Arrays.fill(stormTau, 0f);
    }

    /**
     * Rebuilds the whole mask from one source at true scale: the deck slabs of every 64-block column, the cumulus field
     * (with the world drift of its layer) and the storms and fair cells the source lists within
     * {@link #CELL_QUERY_RADIUS}. The window is centred on (centreX, centreZ). {@code groundY} is passed to the source as
     * for {@link CloudSource#layers}; NaN is sea level. A {@code null} field draws no cumulus.
     */
    public void rebuild(CloudSource source, CumulusField field, double driftX, double driftZ,
                        double centreX, double centreZ, double groundY) {
        clear(centreX, centreZ);
        if (source == null || !Double.isFinite(centreX) || !Double.isFinite(centreZ)
                || !Double.isFinite(driftX) || !Double.isFinite(driftZ)) {
            clamped++;
            return;
        }
        addSceneDecks(source, groundY);
        if (field != null) {
            addCumulusField(source, field, groundY, driftX, driftZ);
        }
        addSceneCells(source, centreX, centreZ);
    }

    /**
     * Adds the fair cloud of one cumulus instance: {@code τ = 0.11 · growth · depth} over the cells whose centres lie
     * inside its footprint radius, in the band from its base to its base plus its depth. A non-finite field is counted.
     */
    public void addCumulus(CumulusInstance c) {
        if (c == null) {
            clamped++;
            return;
        }
        if (!(Double.isFinite(c.x()) && Double.isFinite(c.z()) && Double.isFinite(c.radius())
                && Double.isFinite(c.depth()) && Double.isFinite(c.baseY()) && Double.isFinite(c.growth()))) {
            clamped++;
            return;
        }
        double r = c.radius();
        double depth = c.depth();
        double growth = c.growth();
        if (!(r > 0 && depth > 0 && growth > 0)) {
            return;
        }
        double tau = KAPPA_CUMULUS * Math.min(1, growth) * depth;
        double base = c.baseY();
        double top = base + depth;
        double r2 = r * r;
        for (int iz = lo(c.z() - r, originZ); iz < hi(c.z() + r, originZ); iz++) {
            double dz = centreZ(iz) - c.z();
            for (int ix = lo(c.x() - r, originX); ix < hi(c.x() + r, originX); ix++) {
                double dx = centreX(ix) - c.x();
                if (dx * dx + dz * dz < r2) {
                    addBand(fairBase, fairTop, fairTau, iz * SIDE + ix, base, top, tau);
                }
            }
        }
    }

    /**
     * Adds a deck slab over the rectangle [x0, x1) by [z0, z1): {@code τ = 0.012 · cover · (topY − baseY)} over every cell
     * whose centre lies inside. A slab with no cover or no thickness adds nothing.
     */
    public void addDeck(double x0, double z0, double x1, double z1, double baseY, double topY, double cover) {
        if (!(Double.isFinite(x0) && Double.isFinite(z0) && Double.isFinite(x1) && Double.isFinite(z1)
                && Double.isFinite(baseY) && Double.isFinite(topY) && Double.isFinite(cover))) {
            clamped++;
            return;
        }
        if (!(topY > baseY && cover > 0)) {
            return;
        }
        double tau = KAPPA_DECK * Math.min(1, cover) * (topY - baseY);
        for (int iz = lo(z0, originZ); iz < hi(z1, originZ); iz++) {
            double cz = centreZ(iz);
            if (cz < z0 || cz >= z1) {
                continue;
            }
            for (int ix = lo(x0, originX); ix < hi(x1, originX); ix++) {
                double cx = centreX(ix);
                if (cx >= x0 && cx < x1) {
                    addBand(fairBase, fairTop, fairTau, iz * SIDE + ix, baseY, topY, tau);
                }
            }
        }
    }

    /**
     * Adds one storm at true scale: {@code τ = 0.010 · (dome top − base)} over the cells inside its tower footprint (the
     * widest tier's circle) or its anvil ellipse, in the storm band from the base to the dome top.
     */
    public void addStorm(StormVolume v) {
        if (v == null) {
            clamped++;
            return;
        }
        double base = v.baseY();
        double top = v.elY();
        if (!(top > base)) {
            return;
        }
        double tau = KAPPA_STORM * (top - base);
        double hw = v.tierHalfWidth(0);
        double tcx = v.tierCentreX(0);
        double tcz = v.tierCentreZ(0);
        double reach = Math.max(hw + v.radius() * StormVolume.LEAN_RANDOM,
                StormVolume.ANVIL_DOWNSHEAR * v.anvilReach()) + CELL;
        for (int iz = lo(v.centreZ() - reach, originZ); iz < hi(v.centreZ() + reach, originZ); iz++) {
            double z = centreZ(iz);
            for (int ix = lo(v.centreX() - reach, originX); ix < hi(v.centreX() + reach, originX); ix++) {
                double x = centreX(ix);
                double dx = x - tcx;
                double dz = z - tcz;
                if (dx * dx + dz * dz <= hw * hw || v.inAnvil(x, z)) {
                    addBand(stormBase, stormTop, stormTau, iz * SIDE + ix, base, top, tau);
                }
            }
        }
    }

    /**
     * The shading of a receiver at (x, y, z) from the sun at (sunX, sunY, sunZ), a unit vector toward the sun:
     * {@code 1 − e^(−τ)} along the slant ray, in [0, 1). Zero below {@link #MIN_SUN}, outside the window, or for a
     * non-finite input.
     */
    public double shade(double x, double y, double z, double sunX, double sunY, double sunZ) {
        if (!(Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Double.isFinite(sunX) && Double.isFinite(sunY) && Double.isFinite(sunZ) && sunY > MIN_SUN)) {
            return 0;
        }
        double perStep = STEP / sunY;
        double tau = 0;
        for (double h = y + STEP / 2; h <= CloudGeometry.Y_MAX; h += STEP) {
            double dh = h - y;
            // The Wave-1 ground-shadow throw (DistantStormCloudShadow): the sun's horizontal vector times the height
            // over the sine, never more than MAX_THROW in that unit. A cloud higher than the cap is projected at the cap.
            double scale = Math.min(MAX_THROW, dh / sunY);
            double tx = sunX * scale;
            double tz = sunZ * scale;
            int i = index(x + tx, z + tz);
            if (i >= 0) {
                tau += density(i, h, false) * perStep;
            }
        }
        return 1 - Math.exp(-tau);
    }

    /**
     * The first cloud along an upward sight line from (x, y, z) with direction (dirX, dirY, dirZ), sampled every
     * {@link #STEP} blocks of height: the point where it enters a band, or null. {@code fairOnly} ignores storms. A sight
     * line that is not upward (dirY at or below 0.001) or leaves the window finds nothing.
     */
    public Hit first(double x, double y, double z, double dirX, double dirY, double dirZ, boolean fairOnly) {
        return first(x, y, z, dirX, dirY, dirZ, fairOnly, 0);
    }

    /** For a beam survey, pass through fair cloud below the given vertical optical depth.
     * Storm bands remain blockers regardless of the fair cloud above or below them. */
    public Hit first(double x, double y, double z, double dirX, double dirY, double dirZ, boolean fairOnly,
                     double minFairTau) {
        if (!(Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Double.isFinite(dirX) && Double.isFinite(dirY) && Double.isFinite(dirZ) && dirY > 0.001)) {
            return null;
        }
        double kx = dirX / dirY;
        double kz = dirZ / dirY;
        for (double h = y + STEP / 2; h <= CloudGeometry.Y_MAX; h += STEP) {
            double dh = h - y;
            double px = x + kx * dh;
            double pz = z + kz * dh;
            int i = index(px, pz);
            if (i >= 0 && ((fairTau[i] > 0 && fairTau[i] >= minFairTau && h >= fairBase[i] && h <= fairTop[i])
                    || (!fairOnly && stormTau[i] > 0 && h >= stormBase[i] && h <= stormTop[i]))) {
                return new Hit(px, h, pz);
            }
        }
        return null;
    }

    /** Total optical depth of the cell under (x, z), fair and storm together. Zero outside the window. */
    public double tau(double x, double z) {
        int i = index(x, z);
        return i < 0 ? 0 : fairTau[i] + stormTau[i];
    }

    /** Lowest base of any cloud in the cell under (x, z), or NaN for a clear cell or one outside the window. */
    public double lowestBase(double x, double z) {
        int i = index(x, z);
        if (i < 0 || (fairTau[i] <= 0 && stormTau[i] <= 0)) {
            return Double.NaN;
        }
        double base = Double.POSITIVE_INFINITY;
        if (fairTau[i] > 0) {
            base = Math.min(base, fairBase[i]);
        }
        if (stormTau[i] > 0) {
            base = Math.min(base, stormBase[i]);
        }
        return base;
    }

    /** Highest top of any cloud in the cell under (x, z), or NaN for a clear cell or one outside the window. */
    public double highestTop(double x, double z) {
        int i = index(x, z);
        if (i < 0 || (fairTau[i] <= 0 && stormTau[i] <= 0)) {
            return Double.NaN;
        }
        double top = Double.NEGATIVE_INFINITY;
        if (fairTau[i] > 0) {
            top = Math.max(top, fairTop[i]);
        }
        if (stormTau[i] > 0) {
            top = Math.max(top, stormTop[i]);
        }
        return top;
    }

    /** True when the cell under (x, z) holds a storm. */
    public boolean storm(double x, double z) {
        int i = index(x, z);
        return i >= 0 && stormTau[i] > 0;
    }

    /** Number of cells in the window that hold any cloud. */
    public int cellsWithCloud() {
        int n = 0;
        for (int i = 0; i < CELLS; i++) {
            if (fairTau[i] > 0 || stormTau[i] > 0) {
                n++;
            }
        }
        return n;
    }

    /** Centre X of window column {@code ix} in blocks. */
    private double centreX(int ix) {
        return (originX + ix + 0.5) * CELL_BLOCKS;
    }

    /** Centre Z of window row {@code iz} in blocks. */
    private double centreZ(int iz) {
        return (originZ + iz + 0.5) * CELL_BLOCKS;
    }

    private void addSceneDecks(CloudSource source, double groundY) {
        // Sample the same 64-block world columns as the 8-block window slides.
        // Start with the partial column at each low edge. addDeck clips both ends.
        int firstX = -Math.floorMod(originX, COLUMN_CELLS);
        int firstZ = -Math.floorMod(originZ, COLUMN_CELLS);
        for (int jz = firstZ; jz < SIDE; jz += COLUMN_CELLS) {
            for (int jx = firstX; jx < SIDE; jx += COLUMN_CELLS) {
                double x0 = (originX + jx) * CELL_BLOCKS;
                double x1 = x0 + COLUMN_CELLS * CELL_BLOCKS;
                double z0 = (originZ + jz) * CELL_BLOCKS;
                double z1 = z0 + COLUMN_CELLS * CELL_BLOCKS;
                source.layers((x0 + x1) / 2, (z0 + z1) / 2, groundY, stack);
                if (stack.lowType == LayerStack.STRATUS || stack.lowType == LayerStack.STRATOCUMULUS) {
                    addSlab(x0, z0, x1, z1, DeckField.ofLayer(stack, CloudSource.GROUP_LOW, 0), stack.lowCover);
                }
                addSlab(x0, z0, x1, z1, DeckField.ofLayer(stack, CloudSource.GROUP_MID, 0), stack.midCover);
                addSlab(x0, z0, x1, z1, DeckField.ofLayer(stack, CloudSource.GROUP_HIGH, 0), stack.highCover);
            }
        }
    }

    private void addSlab(double x0, double z0, double x1, double z1, DeckField deck, double cover) {
        if (deck.present) {
            addDeck(x0, z0, x1, z1, deck.baseY, deck.topY, cover);
        }
    }

    private void addCumulusField(CloudSource source, CumulusField field, double groundY, double driftX, double driftZ) {
        instances.clear();
        double x0 = originX * CELL_BLOCKS - driftX;
        double z0 = originZ * CELL_BLOCKS - driftZ;
        field.collect(source, groundY, x0, z0, x0 + SPAN, z0 + SPAN, driftX, driftZ, source.tick(), instances);
        for (CumulusInstance c : instances) {
            addCumulus(c);
        }
    }

    private void addSceneCells(CloudSource source, double centreX, double centreZ) {
        cells.clear();
        source.cells(centreX, centreZ, CELL_QUERY_RADIUS, cells);
        for (CloudCell cell : cells) {
            if (cell.kind() == CloudCell.KIND_FAIR_CUMULUS) {
                addCumulus(new CumulusInstance(cell.id(), cell.x(), cell.z(), cell.r(), cell.topY() - cell.baseY(),
                        cell.baseY(), 1, 0));
            } else {
                StormVolume v = StormVolume.of(cell);
                clamped += v.clamped;
                addStorm(v);
            }
        }
    }

    /** Density (optical depth per block of height) of the bands of cell {@code i} that contain height {@code h}. */
    private double density(int i, double h, boolean fairOnly) {
        double d = 0;
        if (fairTau[i] > 0 && h >= fairBase[i] && h <= fairTop[i]) {
            d += fairTau[i] / Math.max(MIN_THICKNESS, fairTop[i] - fairBase[i]);
        }
        if (!fairOnly && stormTau[i] > 0 && h >= stormBase[i] && h <= stormTop[i]) {
            d += stormTau[i] / Math.max(MIN_THICKNESS, stormTop[i] - stormBase[i]);
        }
        return d;
    }

    private static void addBand(float[] base, float[] top, float[] tau, int i, double b, double t, double amount) {
        if (tau[i] > 0) {
            base[i] = (float) Math.min(base[i], b);
            top[i] = (float) Math.max(top[i], t);
            tau[i] += (float) amount;
        } else {
            base[i] = (float) b;
            top[i] = (float) t;
            tau[i] = (float) amount;
        }
    }

    /** The window cell index of a world point, or −1 outside the window or for a non-finite point. */
    private int index(double x, double z) {
        if (!(Double.isFinite(x) && Double.isFinite(z))) {
            return -1;
        }
        long ix = Math.floorDiv((long) Math.floor(x), (long) CELL_BLOCKS) - originX;
        long iz = Math.floorDiv((long) Math.floor(z), (long) CELL_BLOCKS) - originZ;
        if (ix < 0 || iz < 0 || ix >= SIDE || iz >= SIDE) {
            return -1;
        }
        return (int) (iz * SIDE + ix);
    }

    /** First window column whose cell reaches coordinate {@code v}, clamped to the window. */
    private static int lo(double v, long origin) {
        double c = Math.floor(v / CELL_BLOCKS) - origin;
        return (int) Math.max(0, Math.min(SIDE, c));
    }

    /** One past the last window column whose cell reaches coordinate {@code v}, clamped to the window. */
    private static int hi(double v, long origin) {
        double c = Math.floor(v / CELL_BLOCKS) - origin + 1;
        return (int) Math.max(0, Math.min(SIDE, c));
    }
}
