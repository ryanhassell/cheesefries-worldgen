package org.realisticworldgen.client;

import org.realisticworldgen.surf.SurfMesh;

/**
 * Height corrections for the horizontal surf sheet. Core measures the wave field on integer water levels.
 * Keep its motion, colour and clearance over full water, but fit the mesh to the fluid renderer's corners.
 * Only the worker reads the world. Only tiles differing from full water survive the scan.
 */
final class SurfHeights {
    private static final float FULL = 8f / 9f;
    // The largest SurfMesh step. Smaller steps divide it, aligned to the same world lattice.
    private static final int TILE = 8;
    private final int x0, z0, pitch;
    private final float[][] tiles;

    private SurfHeights(int x, int z, int size) {
        x0 = x;
        z0 = z;
        pitch = size / TILE;
        tiles = new float[pitch * pitch][];
    }

    private int tile(int x, int z) {
        return (z - z0) / TILE * pitch + (x - x0) / TILE;
    }

    private static int cell(int x, int z) {
        return ((z & 7) * TILE + (x & 7)) * 4;
    }

    /** Match FluidRenderer.calculateAverageHeight. Solid or unavailable neighbours have negative height. */
    static float corner(float centre, float sideA, float sideB, float diagonal) {
        if (sideA >= 1 || sideB >= 1) return 1;
        if (sideA <= 0 && sideB <= 0) diagonal = -1;
        if (diagonal >= 1) return 1;
        int c = weight(centre), a = weight(sideA), b = weight(sideB), d = weight(diagonal);
        return (centre * c + sideA * a + sideB * b + diagonal * d) / (c + a + b + d);
    }

    private static int weight(float height) {
        return height < 0 ? 0 : height >= .8f ? 10 : 1;
    }

    /** For a different top block, a bank or the edge of the scan, inspect the neighbour at the original block Y. */
    interface Neighbour {
        float height(int x, int y, int z);
    }

    static final class Scan {
        private final int x0, z0, size;
        private final short[] blockY;
        private final float[] own;

        Scan(int x, int z, int size) {
            if (((x | z | size) & (TILE - 1)) != 0) throw new IllegalArgumentException("unaligned surf scan");
            this.x0 = x;
            this.z0 = z;
            this.size = size;
            blockY = new short[size * size];
            own = new float[blockY.length];
        }

        void water(int x, int y, int z, float height) {
            int i = (z - z0) * size + x - x0;
            blockY[i] = (short) y;
            own[i] = height;
        }

        private float at(int x, int y, int z, Neighbour other) {
            if (x >= x0 && z >= z0 && x < x0 + size && z < z0 + size) {
                int i = (z - z0) * size + x - x0;
                if (blockY[i] == y && own[i] > 0) return own[i];
            }
            return other.height(x, y, z);
        }

        SurfHeights finish(Neighbour other) {
            SurfHeights out = new SurfHeights(x0, z0, size);
            for (int i = 0; i < own.length; i++) {
                float h = own[i];
                if (h <= 0) continue;
                int x = x0 + i % size, z = z0 + i / size, y = blockY[i];
                float w = at(x-1, y, z, other), e = at(x+1, y, z, other);
                float n = at(x, y, z-1, other), s = at(x, y, z+1, other);
                float nw = at(x-1, y, z-1, other), ne = at(x+1, y, z-1, other);
                float sw = at(x-1, y, z+1, other), se = at(x+1, y, z+1, other);
                if (h == FULL && w == h && e == h && n == h && s == h
                        && nw == h && ne == h && sw == h && se == h) continue;
                float a = corner(h, w, n, nw), b = corner(h, e, n, ne);
                float c = corner(h, e, s, se), d = corner(h, w, s, sw);
                if (a == FULL && b == FULL && c == FULL && d == FULL) continue;
                int t = out.tile(x, z);
                float[] patch = out.tiles[t];
                if (patch == null) out.tiles[t] = patch = new float[TILE * TILE * 4];
                int k = cell(x, z);
                patch[k] = a - FULL;
                patch[k + 1] = b - FULL;
                patch[k + 2] = c - FULL;
                patch[k + 3] = d - FULL;
            }
            return out;
        }
    }

    /** Preserve a coarse quad wherever the whole patch has the same offset. */
    private static boolean flat(float[] patch, int x, int z, int size, float offset) {
        for (int j = 0; j < size; j++) {
            int start = cell(x, z + j);
            for (int i = start; i < start + 4 * size; i++) if (patch[i] != offset) return false;
        }
        return true;
    }

    /** One consumer for one mesh. Subdivisions retain the original quad's texture coordinates, colours and light. */
    abstract static class Sheet implements SurfMesh.Sink {
        private final SurfHeights heights;
        private int turn, variant, c00, c10, c11, c01, l00, l10, l11, l01;
        private float y;

        Sheet(SurfHeights heights) { this.heights = heights; }

        abstract void point(float x, float y, float z, int colour, int turn, int variant, float u, float v, int light);

        @Override public final void quad(float x, float z, float x1, float z1, float y, int a, int b, int c, int d) {
            quad(x, z, x1, z1, y, a, b, c, d, 240<<8, 240<<8, 240<<8, 240<<8);
        }

        @Override public final void quad(float x, float z, float x1, float z1, float y, int a, int b, int c, int d,
                                         int la, int lb, int lc, int ld) {
            int bx = (int) x, bz = (int) z;
            turn = SurfMesh.turn(bx, bz);
            variant = SurfMesh.variant(bx, bz);
            c00 = a; c10 = b; c11 = c; c01 = d;
            l00 = la; l10 = lb; l11 = lc; l01 = ld;
            this.y = y;
            float[] patch = heights == null ? null : heights.tiles[heights.tile(bx, bz)];
            emit(patch, bx, bz, (int) (x1 - x), 0, 0, 1);
        }

        private void emit(float[] patch, int x, int z, int size, float u, float v, float span) {
            int i = cell(x, z);
            float a = patch == null ? 0 : patch[i];
            if (patch != null && size > 1 && !flat(patch, x, z, size, a)) {
                int half = size / 2;
                float mid = span / 2;
                emit(patch, x, z, half, u, v, mid);
                emit(patch, x+half, z, half, u+mid, v, mid);
                emit(patch, x, z+half, half, u, v+mid, mid);
                emit(patch, x+half, z+half, half, u+mid, v+mid, mid);
                return;
            }
            float b = patch == null ? 0 : patch[i + 1], c = patch == null ? 0 : patch[i + 2];
            float d = patch == null ? 0 : patch[i + 3];
            if (span == 1) {
                point(x, y+a, z, c00, turn, variant, 0, 0, l00);
                point(x, y+d, z+size, c01, turn, variant, 0, 1, l01);
                point(x+size, y+c, z+size, c11, turn, variant, 1, 1, l11);
                point(x+size, y+b, z, c10, turn, variant, 1, 0, l10);
            } else {
                split(x, y+a, z, u, v);
                split(x, y+d, z+size, u, v+span);
                split(x+size, y+c, z+size, u+span, v+span);
                split(x+size, y+b, z, u+span, v);
            }
        }

        private void split(int x, float y, int z, float u, float v) {
            // Match the two original triangles, joined along the 00-to-11 diagonal.
            int side = u > v ? c10 : c01, light = u > v ? l10 : l01;
            // Steps are 1, 2, 4 or 8. Their weights are exact in eighths.
            int a = TILE - (int)(TILE * Math.max(u, v)), c = (int)(TILE * Math.min(u, v));
            int b = TILE - a - c;
            int colour = mix(c00, side, c11, a, b, c), l = mix(l00, light, l11, a, b, c);
            point(x, y, z, colour, turn, variant, u, v, l);
        }

        private static int mix(int first, int second, int third, int a, int b, int c) {
            // Two channels per word with room for the weighted sum and half a unit for rounding.
            int mask = 0x00ff00ff, half = 0x00040004;
            int rb = (first & mask)*a + (second & mask)*b + (third & mask)*c + half;
            int ag = (first >>> 8 & mask)*a + (second >>> 8 & mask)*b + (third >>> 8 & mask)*c + half;
            return (rb >>> 3 & mask) | (ag << 5 & ~mask);
        }
    }
}
