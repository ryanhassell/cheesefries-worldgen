package org.realisticworldgen.client.clouds;

/**
 * The three styles' level-of-detail tables (CLOUD-RENDERER.md 1.4): the horizontal cell size {@code c(n)} of level
 * {@code n}, and the pixel size {@code k} a cell must cover at its switch distance. Pure: no Minecraft types.
 *
 * <ul>
 *   <li>{@link #A} "Vanilla, evolved": {@code c(n) = 12·2ⁿ} for n = 0..6, so 768 is the top level; k = 4.4 px.</li>
 *   <li>{@link #B} "Puffy voxel": {@code c(n) = 2·2ⁿ} for n = 0..4, so 32 is the top level; k = 2.0 px. From level 4 a
 *       tile is meshed by style A's mesher ({@link #meshedByA}).</li>
 *   <li>{@link #C} "Soft volumetric": {@code c(n) = 4·2ⁿ} for n = 0..6; k = 7.0 px. The grid lives in the shader, so
 *       only the cell size matters here.</li>
 * </ul>
 *
 * <p>Every cell size divides the 768-block tile ({@link SkyTileGrid#TILE}), which {@code SkyTileGridTests} checks.
 */
public enum StyleLodTable {
    A(12.0, 6, 4.4, Integer.MAX_VALUE),
    B(2.0, 4, 2.0, 4),
    C(4.0, 6, 7.0, Integer.MAX_VALUE);

    private final double baseCell;
    private final int maxLevel;
    private final double pixels;
    private final int meshedByAFrom;

    StyleLodTable(double baseCell, int maxLevel, double pixels, int meshedByAFrom) {
        this.baseCell = baseCell;
        this.maxLevel = maxLevel;
        this.pixels = pixels;
        this.meshedByAFrom = meshedByAFrom;
    }

    /** The coarsest level of this table. Levels run from 0 (finest) to this value. */
    public int maxLevel() {
        return maxLevel;
    }

    /** The horizontal cell size of a level in blocks, {@code c(n) = c(0)·2ⁿ}. A level outside the table is clamped. */
    public double cellSize(int level) {
        int n = Math.max(0, Math.min(maxLevel, level));
        return baseCell * (1 << n);
    }

    /** The pixel size {@code k} a cell must cover at its switch distance. */
    public double pixelsRequired() {
        return pixels;
    }

    /** Whether a tile of this level is meshed by style A's mesher (style B from level 4; never for A or C). */
    public boolean meshedByA(int level) {
        return level >= meshedByAFrom;
    }
}
