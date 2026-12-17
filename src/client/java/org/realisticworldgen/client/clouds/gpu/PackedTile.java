package org.realisticworldgen.client.clouds.gpu;

import org.realisticworldgen.client.clouds.PackedFace;

/**
 * What a mesher hands the render thread for one sky tile (CLOUD-RENDERER.md 2.1): the packed body faces, the packed
 * rim faces (style B's translucent shell; empty for A), and the tile's placement. The origin is in world blocks (double,
 * so the camera is subtracted before the cast to float); the cell size is the tile's LOD cell in blocks.
 *
 * <p>Immutable after construction: the byte arrays are shared, not copied, and must not be modified.
 */
public record PackedTile(long key, Faces body, Faces rim,
                         double originX, double originY, double originZ,
                         float cellX, float cellY, float cellZ) {
    public PackedTile {
        body = body == null ? Faces.EMPTY : body;
        rim = rim == null ? Faces.EMPTY : rim;
    }

    /** Packed faces with their six direction ranges: direction {@code d} is faces {@code [start[d], start[d + 1])}. */
    public record Faces(byte[] bytes, int[] start) {
        public static final Faces EMPTY = new Faces(new byte[0], new int[PackedFace.DIRECTIONS + 1]);

        public Faces {
            bytes = bytes == null ? new byte[0] : bytes;
            int faces = bytes.length / PackedFace.BYTES;
            int[] fixed = new int[PackedFace.DIRECTIONS + 1];
            // A malformed range table is replaced by one range holding every face (direction 0), so a draw never
            // reads past the buffer; the direction cull then simply draws that range.
            boolean ok = start != null && start.length == PackedFace.DIRECTIONS + 1 && start[0] == 0
                    && start[PackedFace.DIRECTIONS] == faces;
            for (int d = 0; ok && d < PackedFace.DIRECTIONS; d++) {
                ok = start[d] <= start[d + 1];
            }
            if (ok) {
                System.arraycopy(start, 0, fixed, 0, fixed.length);
            } else {
                for (int d = 1; d <= PackedFace.DIRECTIONS; d++) {
                    fixed[d] = faces;
                }
            }
            start = fixed;
        }

        /** Wraps a builder's output. */
        public static Faces of(PackedFace.Packed packed) {
            if (packed == null) {
                return EMPTY;
            }
            int[] start = new int[PackedFace.DIRECTIONS + 1];
            for (int d = 0; d < PackedFace.DIRECTIONS; d++) {
                start[d] = packed.firstFace(d);
            }
            start[PackedFace.DIRECTIONS] = packed.faces();
            return new Faces(packed.bytes(), start);
        }

        public int faces() {
            return bytes.length / PackedFace.BYTES;
        }

        /** Bytes that carry whole faces (a trailing partial face is never uploaded). */
        public int byteLength() {
            return faces() * PackedFace.BYTES;
        }
    }
}
