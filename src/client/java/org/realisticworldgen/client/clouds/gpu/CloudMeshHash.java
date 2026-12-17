package org.realisticworldgen.client.clouds.gpu;

/**
 * The dither hash of {@code rwg_cloud_mesh.vsh}, mirrored with int arithmetic (CLOUD-LIVE.md CL-8). The shader hashes the
 * WORLD cell: the tile-local cell plus the {@code CellOrigin} (the mesh origin in level cells, bound as
 * {@code DynamicTransforms.ModelOffset}), so a re-captured mesh that moved by whole cells keeps the hash of every cell
 * both versions have, and a cross-fade dithers only the faces one version has.
 */
public final class CloudMeshHash {
    private CloudMeshHash() {}

    /** The integer cell hash, 0..1 (the shader's {@code cellHash}, uint arithmetic). */
    public static float cell(int x, int y, int z) {
        int h = x * 0x8DA6B343 ^ y * 0xD8163841 ^ z * 0xCB1AB31F;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        return (h & 0xFFFF) / 65535f;
    }

    /** The hash of a tile-local cell of a mesh whose origin is {@code (ox, oy, oz)} in level cells. */
    public static float cell(int x, int y, int z, int ox, int oy, int oz) {
        return cell(x + ox, y + oy, z + oz);
    }

    /** The mesh origin along one axis in level cells: {@code round(origin / cell)} (exact for float up to 2^24). */
    public static int originCell(double origin, double cellSize) {
        return (int) Math.round(origin / cellSize);
    }
}
