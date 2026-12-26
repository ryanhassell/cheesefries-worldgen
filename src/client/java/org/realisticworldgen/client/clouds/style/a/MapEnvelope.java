package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.MapLevels;

/**
 * The deck of one sky tile, read from the cloud map (CLOUD-MAP.md 2.3): one run per {@code on} cell, {@code [base, top)}
 * rounded to the level's layer, plus the scud rule of {@link StyleAEnvelope.Deck}. It replaces the per-rectangle deck
 * envelopes: no squares, no tile means, no per-tile carry. The cells are the words of a {@link
 * org.realisticworldgen.client.clouds.map.TileMapView} (levels 0 to 3) or, at level 4, the 2 x 2 derivation of level 3.
 */
final class MapEnvelope extends StyleAEnvelope {
    /** Typical deck thickness less the lump depth: a constant, so a flip elsewhere never re-lights the tile. */
    static final double DEPTH_OFFSET = 24;

    final boolean rainBank;
    private final int[] words;
    private final int cells;
    private final double x0, z0, cellSize;

    private MapEnvelope(int lod, double y0, double topY, double x0, double z0, int[] words, int cells, boolean rainBank) {
        super(KIND_DECK, lod, y0, topY, x0, z0, x0 + SkyTileGrid.TILE - 1e-6, z0 + SkyTileGrid.TILE - 1e-6, DECK_AMB_SCALE, DECK_OCCLUSION,
                DEPTH_OFFSET, 20, 1, 150);
        this.rainBank = rainBank;
        this.words = words;
        this.cells = cells;
        this.x0 = x0;
        this.z0 = z0;
        this.cellSize = StyleAMesher.cellSize(lod);
    }

    /** The words of a tile at {@code lod}: the view's words, or at level 4 the derivation of the level 3 words. */
    static int[] wordsAt(int[] words3, int cells3, int lod, long tieSeed) {
        if (lod < 4) {
            return words3;
        }
        int n = cells3 / 2;
        int[] out = new int[n * n];
        int[] kids = new int[4];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                kids[0] = words3[(2 * j) * cells3 + 2 * i];
                kids[1] = words3[(2 * j) * cells3 + 2 * i + 1];
                kids[2] = words3[(2 * j + 1) * cells3 + 2 * i];
                kids[3] = words3[(2 * j + 1) * cells3 + 2 * i + 1];
                out[j * n + i] = MapLevels.derive(kids, 15, 4, tieSeed * 31 + j * 1_000_003L + i);
            }
        }
        return out;
    }

    /** Lowest base and highest top over the {@code on} cells, in blocks, or null when no cell is on. */
    static double[] extent(int[] words) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int w : words) {
            if (MapLevels.isOn(w)) {
                lo = Math.min(lo, CloudMap.toY(MapLevels.base(w)));
                hi = Math.max(hi, CloudMap.toY(MapLevels.top(w)));
            }
        }
        return lo > hi ? null : new double[] {lo, hi};
    }

    /** The envelope of a tile, or null when no cell is on. {@code words} are those of {@code lod} (see {@link #wordsAt}). */
    static StyleAEnvelope of(int[] words, int cells, int lod, double x0, double z0, boolean rainBank) {
        double[] e = extent(words);
        if (e == null) {
            return null;
        }
        double layer = StyleAMesher.layerSize(lod);
        double y0 = Math.floor((e[0] - 24) / layer) * layer;
        return new MapEnvelope(lod, y0, e[1] + 1, x0, z0, words, cells, rainBank).build();
    }

    @Override
    int[] compute(double x, double z) {
        int i = Math.max(0, Math.min(cells - 1, (int) Math.floor((x - x0) / cellSize)));
        int j = Math.max(0, Math.min(cells - 1, (int) Math.floor((z - z0) / cellSize)));
        int w = words[j * cells + i];
        if (!MapLevels.isOn(w)) {
            return EMPTY;
        }
        double baseY = CloudMap.toY(MapLevels.base(w)), topY = CloudMap.toY(MapLevels.top(w));
        int lo = (int) Math.round((baseY - y0) / layer);
        int hi = Math.max(lo + 1, (int) Math.round((topY - y0) / layer));
        if (MapLevels.isScud(w) && layer <= 8) {
            double scud = valueNoise(x / 31, z / 31, SALT_SCUD);
            if (scud > 0.76 && hash01(x, z, SALT_SCUD ^ 99) > 0.3) {
                int slo = (int) Math.floor((baseY - 14 - y0) / layer);
                int shi = slo + 1 + (scud > 0.86 ? 1 : 0);
                if (shi < lo && shi > slo) {
                    return new int[] {slo, shi, lo, hi};
                }
            }
        }
        return new int[] {lo, hi};
    }
}
