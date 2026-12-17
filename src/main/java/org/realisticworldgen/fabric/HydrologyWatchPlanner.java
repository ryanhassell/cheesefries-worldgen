package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.atmosphere.PrecipitationLedger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Which model cells the router manager asks the ledger to watch (PHASE3-TASKS section 1, "Publication"): for every
 * player the cells within {@value #RADIUS_BLOCKS} blocks, at most {@value #PER_PLAYER} per player, nearest first; the
 * catchments of the slot canyons and dry washes near players first of all (the flash-flood triggers read the ring and
 * nothing else); at most {@link PrecipitationLedger#MAX_WATCHED} cells in all. Pure: plane topologies only (a cube is
 * refused by the router, so it never gets here).
 *
 * <p>Distance is the minimum image on a WRAPPED plane: a player at the east edge is near the cells at the west edge.
 * A BOUNDED plane simply has no cells off its edge. Cell indices are {@code z * n + x} on face 0, the same as
 * {@code PlanetGrid.index} and the ledger's model cells.
 */
public final class HydrologyWatchPlanner {
    public static final int RADIUS_BLOCKS = 1_024;
    public static final int PER_PLAYER = 512;
    public static final int TOTAL = PrecipitationLedger.MAX_WATCHED;
    /** The watch is renewed this often (server ticks) and lasts {@link #UNTIL_TICKS} weather ticks. */
    public static final long PERIOD_TICKS = 100;
    public static final long UNTIL_TICKS = 6_400;
    /** The 512 nearest cells lie within a circle of about 13 cells' radius; scanning a square of this half-width finds them all. */
    private static final int MAX_HALF_WIDTH = 15;

    /** The cells to watch, most important first, and what was left out. */
    public record Plan(int[] cells, int extraCells, int playerCells, int droppedByTotal, int droppedByPlayerCap) {}

    private final int n;
    private final double side;
    private final boolean wrapped;
    private final double cellWidth;

    /**
     * @param resolution cells per side of the model grid ({@code config.resolution()})
     * @param side       blocks per side of the plane ({@code config.side()})
     * @param wrapped    whether the plane wraps ({@code Topology.WRAPPED})
     */
    public HydrologyWatchPlanner(int resolution, double side, boolean wrapped) {
        if (resolution < 1 || !(side > 0)) throw new IllegalArgumentException("invalid watch geometry");
        this.n = resolution;
        this.side = side;
        this.wrapped = wrapped;
        this.cellWidth = side / resolution;
    }

    public double cellWidth() {
        return cellWidth;
    }

    /** Block coordinate of a cell centre along one axis. */
    private double centre(int index) {
        return (index + .5) * cellWidth - side / 2;
    }

    /** The distance in blocks from a block position to the centre of a cell (minimum image when WRAPPED). */
    public double distance(int cell, double blockX, double blockZ) {
        double dx = axis(centre(cell % n), blockX), dz = axis(centre(cell / n), blockZ);
        return Math.hypot(dx, dz);
    }

    private double axis(double cellCentre, double position) {
        double d = Math.abs(cellCentre - position);
        if (!wrapped) return d;
        d %= side;
        return Math.min(d, side - d);
    }

    /** The cell containing a block column, or -1 off a BOUNDED map. */
    public int cellAt(double blockX, double blockZ) {
        int x = (int) Math.floor((blockX / side + .5) * n), z = (int) Math.floor((blockZ / side + .5) * n);
        if (wrapped) return Math.floorMod(z, n) * n + Math.floorMod(x, n);
        return x < 0 || z < 0 || x >= n || z >= n ? -1 : z * n + x;
    }

    /** The cells within the watch radius of one position, nearest first (ties by index), at most {@link #PER_PLAYER}. */
    public int[] playerCells(double blockX, double blockZ) {
        return playerCells(blockX, blockZ, null);
    }

    private int[] playerCells(double blockX, double blockZ, int[] droppedOut) {
        int half = (int) Math.min(MAX_HALF_WIDTH, Math.ceil(RADIUS_BLOCKS / cellWidth) + 1);
        int cx = (int) Math.floor((blockX / side + .5) * n), cz = (int) Math.floor((blockZ / side + .5) * n);
        record Candidate(int cell, double distance) {}
        List<Candidate> found = new ArrayList<>();
        java.util.BitSet seen = n <= 64 ? new java.util.BitSet(n * n) : null;
        for (int dz = -half; dz <= half; dz++) {
            for (int dx = -half; dx <= half; dx++) {
                int x = cx + dx, z = cz + dz;
                if (wrapped) {
                    x = Math.floorMod(x, n);
                    z = Math.floorMod(z, n);
                } else if (x < 0 || z < 0 || x >= n || z >= n) {
                    continue;
                }
                int cell = z * n + x;
                if (seen != null) {
                    if (seen.get(cell)) continue;
                    seen.set(cell);
                }
                double d = distance(cell, blockX, blockZ);
                if (d <= RADIUS_BLOCKS) found.add(new Candidate(cell, d));
            }
        }
        found.sort(Comparator.comparingDouble(Candidate::distance).thenComparingInt(Candidate::cell));
        int keep = Math.min(PER_PLAYER, found.size());
        if (droppedOut != null) droppedOut[0] = found.size() - keep;
        int[] out = new int[keep];
        for (int i = 0; i < keep; i++) out[i] = found.get(i).cell();
        return out;
    }

    /**
     * The watch plan: {@code extra} (catchments, already unique and in priority order) first, then every player's cells,
     * merged nearest first by the smallest distance to any player, the whole list unique and at most {@link #TOTAL}.
     *
     * @param players {@code {x, z}} block positions
     */
    public Plan plan(List<double[]> players, int[] extra) {
        int[] dropped = new int[1];
        int droppedByCap = 0;
        java.util.HashMap<Integer, Double> best = new java.util.HashMap<>();
        for (double[] p : players) {
            int[] cells = playerCells(p[0], p[1], dropped);
            droppedByCap += dropped[0];
            for (int cell : cells) best.merge(cell, distance(cell, p[0], p[1]), Math::min);
        }
        List<Integer> merged = new ArrayList<>(best.keySet());
        merged.sort(Comparator.<Integer>comparingDouble(best::get).thenComparingInt(Integer::intValue));
        int[] out = new int[Math.min(TOTAL, extra.length + merged.size())];
        java.util.HashSet<Integer> taken = new java.util.HashSet<>();
        int count = 0, extras = 0, droppedByTotal = 0;
        for (int cell : extra) {
            if (count == out.length) {
                droppedByTotal++;
                continue;
            }
            if (taken.add(cell)) {
                out[count++] = cell;
                extras++;
            }
        }
        int fromPlayers = 0;
        for (int cell : merged) {
            if (taken.contains(cell)) continue;
            if (count == TOTAL) {
                droppedByTotal++;
                continue;
            }
            taken.add(cell);
            out[count++] = cell;
            fromPlayers++;
        }
        return new Plan(Arrays.copyOf(out, count), extras, fromPlayers, droppedByTotal, droppedByCap);
    }
}
