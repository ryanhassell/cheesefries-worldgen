package org.realisticworldgen.client.clouds.map;

import java.util.Arrays;

/**
 * An immutable copy of one tile's cells at one level (CLOUD-MAP.md 2.1): {@code cells x cells} words, 64 x 64 ints (16 KB)
 * at level 0. A mesh job gets this copy, so mesh jobs never read the live map. Cell {@code (i, j)} is the cell at
 * {@code tx * cells + i}, {@code tz * cells + j} of the level's lattice.
 */
public final class TileMapView {
    private final MapTile tile;
    private final int cells;
    private final int[] words;

    TileMapView(MapTile tile, int cells, int[] words) {
        this.tile = tile;
        this.cells = cells;
        this.words = words;
    }

    public MapTile tile() { return tile; }

    /** Cells per side. */
    public int cells() { return cells; }

    public int word(int i, int j) { return words[j * cells + i]; }

    public boolean on(int i, int j) { return MapLevels.isOn(word(i, j)); }

    /** Number of cells that are on. */
    public int onCount() {
        int n = 0;
        for (int w : words) {
            if (MapLevels.isOn(w)) {
                n++;
            }
        }
        return n;
    }

    /** A copy of the words, row by row (z-major). */
    public int[] wordsCopy() { return words.clone(); }

    @Override
    public boolean equals(Object o) {
        return o instanceof TileMapView v && v.tile.equals(tile) && Arrays.equals(v.words, words);
    }

    @Override
    public int hashCode() { return tile.hashCode() * 31 + Arrays.hashCode(words); }
}
