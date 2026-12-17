package org.realisticworldgen.client.clouds;

import org.realisticworldgen.client.clouds.gpu.PackedTile;

/** Bottom face of the low cloud layer over the eye, in the tile actually uploaded to the GPU. */
public record LowDeck(double baseY, int lightWord) {
    public static final LowDeck CLEAR = new LowDeck(Double.NaN, 0);

    /** Nimbostratus shares the low base but is meshed in the middle layer (see LayerStack). */
    public static boolean merged(double midCover, double midBase, double lowBase) {
        return midCover > 0 && Math.abs(midBase - lowBase) < 1;
    }

    /** A cell lookup is shared by all the frames for which the same tile cell is overhead. */
    public static final class Probe {
        private PackedTile tile;
        private int lastX, lastZ;
        private LowDeck last = CLEAR;

        public LowDeck read(PackedTile mesh, double cloudX, double cloudZ) {
            if (mesh == null) {
                tile = null;
                return last = CLEAR;
            }
            int x = (int) Math.floor((cloudX - mesh.originX()) / mesh.cellX());
            int z = (int) Math.floor((cloudZ - mesh.originZ()) / mesh.cellZ());
            if (tile == mesh && x == lastX && z == lastZ) return last;
            tile = mesh;
            lastX = x;
            lastZ = z;
            last = CLEAR;
            var faces = mesh.body();
            byte[] bytes = faces.bytes();
            int down = CloudPalette.FACE_DOWN;
            int end = faces.start()[down + 1] * PackedFace.BYTES;
            for (int i = faces.start()[down] * PackedFace.BYTES; i < end; i += PackedFace.BYTES) {
                int position = word(bytes, i);
                if (PackedFace.x(position) != x || PackedFace.z(position) != z) continue;
                // A detached scud fragment may lie below the main deck. Use the continuous bank above it.
                double y = mesh.originY() + PackedFace.y(position) * mesh.cellY();
                if (!(last.baseY >= y)) last = new LowDeck(y, word(bytes, i + 4));
            }
            return last;
        }

        private static int word(byte[] b, int i) {
            return (b[i] & 255) | (b[i + 1] & 255) << 8 | (b[i + 2] & 255) << 16 | b[i + 3] << 24;
        }
    }
}
