package org.realisticworldgen.client.clouds;

import java.util.Arrays;

/**
 * One cloud face as the GPU reads it (CLOUD-RENDERER.md 2.1, mirrored by {@code rwg_cloud_mesh.vsh}): 8 bytes, two
 * little-endian uint32 words, one instance per face.
 *
 * <pre>
 * word0  bits 0-9 cell X, 10-19 cell Z (0..1023, tile-local), 20-31 cell Y (0..4095, from the tile's base Y)
 * word1  bits 0-2 direction (vanilla Direction 3D value: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east),
 *        bit 3 rim, bits 4-7 thinness toward the light (0..15), bits 8-31 baked colour 8:8:8 with R at bits 24-31,
 *        G at 16-23 and B at 8-15 (the spike's order)
 * </pre>
 *
 * <p>A {@link Builder} collects faces in any order and packs them into one {@code byte[]} sorted by direction, so each
 * direction is one contiguous range ({@link Packed}). Out-of-range numeric fields are clamped and counted, and a face
 * with a direction outside 0..5 is rejected and counted; nothing throws in a render or tick path.
 *
 * <p>Pure: imports only {@code java.*}, so focused tests run without Minecraft.
 */
public final class PackedFace {
    /** Bytes per face: two uint32 words. */
    public static final int BYTES = 8;
    /** Vanilla Direction 3D values 0..5. */
    public static final int DIRECTIONS = 6;
    public static final int MAX_CELL_X = 1023;
    public static final int MAX_CELL_Z = 1023;
    public static final int MAX_CELL_Y = 4095;
    public static final int MAX_THIN = 15;
    /** Colour as 0xRRGGBB. */
    public static final int MAX_RGB = 0xFFFFFF;

    private PackedFace() {}

    /**
     * Encodes word0. The inputs must already be in range; {@link Builder#add} clamps before calling this.
     */
    public static int word0(int x, int y, int z) {
        return (x & MAX_CELL_X) | ((z & MAX_CELL_Z) << 10) | ((y & MAX_CELL_Y) << 20);
    }

    /**
     * Encodes word1. The inputs must already be in range; {@link Builder#add} clamps and rejects before calling this.
     */
    public static int word1(int direction, boolean rim, int thin, int rgb) {
        return (direction & 7) | (rim ? 8 : 0) | ((thin & MAX_THIN) << 4) | ((rgb & MAX_RGB) << 8);
    }

    /** Decoders, matching the GLSL bit operations in {@code rwg_cloud_mesh.vsh}. */
    public static int x(int word0) {
        return word0 & MAX_CELL_X;
    }

    public static int z(int word0) {
        return (word0 >>> 10) & MAX_CELL_Z;
    }

    public static int y(int word0) {
        return word0 >>> 20;
    }

    public static int direction(int word1) {
        return word1 & 7;
    }

    public static boolean rim(int word1) {
        return (word1 & 8) != 0;
    }

    public static int thin(int word1) {
        return (word1 >>> 4) & MAX_THIN;
    }

    /** The colour as 0xRRGGBB. */
    public static int rgb(int word1) {
        return word1 >>> 8;
    }

    /** Writes the two words at {@code offset} in little-endian byte order (the order the GPU reads a uint32). */
    public static void writeLittleEndian(byte[] out, int offset, int word0, int word1) {
        putLe(out, offset, word0);
        putLe(out, offset + 4, word1);
    }

    private static void putLe(byte[] out, int at, int word) {
        out[at] = (byte) word;
        out[at + 1] = (byte) (word >>> 8);
        out[at + 2] = (byte) (word >>> 16);
        out[at + 3] = (byte) (word >>> 24);
    }

    /** Collects faces and packs them into direction-sorted bytes. Not thread-safe: one builder per worker task. */
    public static final class Builder {
        private int[] words = new int[2 * 256];
        private int count;
        private final int[] perDirection = new int[DIRECTIONS];
        private long clamped;
        private long rejected;

        /**
         * Adds one face. Coordinates, thinness and colour are clamped into range (each clamped field counts once in
         * {@link #clamped()}). A direction outside 0..5 rejects the face (counted in {@link #rejected()}).
         *
         * @return whether the face was stored
         */
        public boolean add(int x, int y, int z, int direction, boolean rim, int thin, int rgb) {
            if (direction < 0 || direction >= DIRECTIONS) {
                rejected++;
                return false;
            }
            int cx = clampCount(x, 0, MAX_CELL_X);
            int cy = clampCount(y, 0, MAX_CELL_Y);
            int cz = clampCount(z, 0, MAX_CELL_Z);
            int ct = clampCount(thin, 0, MAX_THIN);
            int cc = clampCount(rgb, 0, MAX_RGB);
            if (count == words.length / 2) {
                words = Arrays.copyOf(words, words.length * 2);
            }
            words[2 * count] = word0(cx, cy, cz);
            words[2 * count + 1] = word1(direction, rim, ct, cc);
            perDirection[direction]++;
            count++;
            return true;
        }

        private int clampCount(int value, int min, int max) {
            if (value < min) {
                clamped++;
                return min;
            }
            if (value > max) {
                clamped++;
                return max;
            }
            return value;
        }

        /** Faces stored so far. */
        public int size() {
            return count;
        }

        /** Numeric fields clamped into range since construction or the last {@link #clear()}. */
        public long clamped() {
            return clamped;
        }

        /** Faces rejected for a direction outside 0..5. */
        public long rejected() {
            return rejected;
        }

        /** Forgets every face and counter, keeping the buffer for reuse. */
        public void clear() {
            count = 0;
            Arrays.fill(perDirection, 0);
            clamped = 0;
            rejected = 0;
        }

        /**
         * Packs the stored faces: a stable counting sort by direction into one byte array of {@code size() * 8} bytes,
         * little-endian. Arrival order is kept within each direction.
         */
        public Packed pack() {
            int[] start = new int[DIRECTIONS + 1];
            for (int d = 0; d < DIRECTIONS; d++) {
                start[d + 1] = start[d] + perDirection[d];
            }
            int[] cursor = Arrays.copyOf(start, DIRECTIONS);
            byte[] bytes = new byte[count * BYTES];
            for (int i = 0; i < count; i++) {
                int word1 = words[2 * i + 1];
                int slot = cursor[direction(word1)]++;
                writeLittleEndian(bytes, slot * BYTES, words[2 * i], word1);
            }
            return new Packed(bytes, start);
        }
    }

    /**
     * A packed tile: {@code bytes} holds the faces sorted by direction, and direction {@code d} occupies faces
     * {@code [firstFace(d), firstFace(d) + faceCount(d))}. The six ranges are contiguous and cover every face.
     */
    public static final class Packed {
        private final byte[] bytes;
        private final int[] faceStart;

        private Packed(byte[] bytes, int[] faceStart) {
            this.bytes = bytes;
            this.faceStart = faceStart;
        }

        /** The packed bytes, shared (not copied): do not modify. */
        public byte[] bytes() {
            return bytes;
        }

        /** Total faces. */
        public int faces() {
            return bytes.length / BYTES;
        }

        /** First face of direction {@code direction}'s range. */
        public int firstFace(int direction) {
            return faceStart[checkDirection(direction)];
        }

        /** Faces in direction {@code direction}'s range. */
        public int faceCount(int direction) {
            int d = checkDirection(direction);
            return faceStart[d + 1] - faceStart[d];
        }

        /** Byte offset of direction {@code direction}'s range. */
        public int byteOffset(int direction) {
            return firstFace(direction) * BYTES;
        }

        /** A query outside 0..5 is clamped to the nearest range, so a render path never throws. */
        private static int checkDirection(int direction) {
            return Math.max(0, Math.min(DIRECTIONS - 1, direction));
        }
    }
}
