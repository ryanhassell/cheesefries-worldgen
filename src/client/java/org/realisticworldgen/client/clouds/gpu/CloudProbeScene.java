package org.realisticworldgen.client.clouds.gpu;

import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.FaceLightTerms;
import org.realisticworldgen.client.clouds.PackedFace;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The fixed geometry of the in-game spike probe (CLOUD-RENDERER.md 2.7), placed once from where the player stands and
 * looks when the probe is switched on:
 *
 * <ol>
 *   <li>three style-A test cubes (flat-shaded 12 x 4 x 12 cells, vanilla face factors) at 100 m, 1.5 km and 20 km, the
 *       last centred at Y 1,000, above the build limit and far past the level's far plane;</li>
 *   <li>one style-B rim cube (2-block cells, every face a translucent rim, 8 blocks across) 24 blocks away at eye level,
 *       its base 1.5 blocks under the eye, to be seen in front of water;</li>
 *   <li>one style-C test sphere of radius 40 at 300 m. CR17's march draws no cumulus-typed layer texel, so since CR18
 *       the probe gives the march one cumulus record there ({@link CloudProbeMarch}); the sphere's layer map below is
 *       kept bound but no longer read.</li>
 * </ol>
 *
 * <p>All faces live in one byte array (one GPU buffer, uploaded once); each object is a contiguous run of it with its
 * own placement and its own six direction ranges. Pure: no Minecraft imports.
 */
public final class CloudProbeScene {
    public static final double A_NEAR_DISTANCE = 100, A_MID_DISTANCE = 1_500, A_FAR_DISTANCE = 20_000;
    public static final double A_FAR_CENTRE_Y = 1_000;
    public static final double RIM_DISTANCE = 24;
    public static final double SPHERE_DISTANCE = 300, SPHERE_RADIUS = 40;
    /** Bearings from the look direction, degrees, positive to the right: the 20 km cube is straight ahead. */
    public static final double A_NEAR_BEARING = -12, A_MID_BEARING = -35, SPHERE_BEARING = 12, RIM_BEARING = 40;
    /** Layer map of the sphere: texels across and blocks per texel (covers 128 blocks around the sphere). */
    public static final int LAYER_TEXELS = 64;
    public static final double LAYER_BLOCKS_PER_TEXEL = 2;
    /** Half floats per layer-map texel (RGBA16F: base Y, top Y, cover, type). */
    public static final int LAYER_CHANNELS = 4;
    /** Layer type the march draws (a >= 0.5). */
    public static final float TYPE_CUMULUS = 1;

    /** One probe object: a contiguous run of faces in {@link #faces} with its own placement. */
    public record ProbeObject(String name, boolean rim, double originX, double originY, double originZ,
                              float cellX, float cellY, float cellZ, int cellsX, int cellsY, int cellsZ,
                              int firstFace, int[] start, double distance) {
        /** Faces in the object's run. */
        public int faces() {
            return start[6] - start[0];
        }

        /** World bounds: min x, y, z, max x, y, z. */
        public double[] bounds() {
            return new double[] {originX, originY, originZ,
                originX + cellsX * (double) cellX, originY + cellsY * (double) cellY, originZ + cellsZ * (double) cellZ};
        }

        public double centreX() {
            return originX + cellsX * (double) cellX / 2;
        }

        public double centreY() {
            return originY + cellsY * (double) cellY / 2;
        }

        public double centreZ() {
            return originZ + cellsZ * (double) cellZ / 2;
        }
    }

    private final byte[] faces;
    private final List<ProbeObject> objects;
    private final double sphereX, sphereY, sphereZ;
    private final double layerOriginX, layerOriginZ;
    private final byte[] layerMap;
    private final double anchorX, anchorY, anchorZ, yawDeg;

    private CloudProbeScene(byte[] faces, List<ProbeObject> objects, double sphereX, double sphereY, double sphereZ,
                            double layerOriginX, double layerOriginZ, byte[] layerMap,
                            double anchorX, double anchorY, double anchorZ, double yawDeg) {
        this.faces = faces;
        this.objects = objects;
        this.sphereX = sphereX;
        this.sphereY = sphereY;
        this.sphereZ = sphereZ;
        this.layerOriginX = layerOriginX;
        this.layerOriginZ = layerOriginZ;
        this.layerMap = layerMap;
        this.anchorX = anchorX;
        this.anchorY = anchorY;
        this.anchorZ = anchorZ;
        this.yawDeg = yawDeg;
    }

    /**
     * Places the probe from the player's eye position and horizontal look direction (Minecraft yaw in degrees: 0 looks
     * toward +Z, 90 toward -X). A non-finite input is replaced by 0 (or Y 64).
     */
    public static CloudProbeScene build(double eyeX, double eyeY, double eyeZ, double yawDeg) {
        double ex = Double.isFinite(eyeX) ? eyeX : 0, ey = Double.isFinite(eyeY) ? eyeY : 64, ez = Double.isFinite(eyeZ) ? eyeZ : 0;
        double yaw = Double.isFinite(yawDeg) ? yawDeg : 0;
        double rad = Math.toRadians(yaw);
        double fx = -Math.sin(rad), fz = Math.cos(rad);   // forward
        double rx = -fz, rz = fx;                         // the player's right hand

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        List<ProbeObject> objects = new ArrayList<>();
        int[] next = {0};
        // Each object at its design distance, on its own bearing so none hides another from the anchor.
        double[] p = at(fx, fz, rx, rz, A_NEAR_DISTANCE, A_NEAR_BEARING);
        objects.add(cube("A cube 100 m", false, ex + p[0], ey + 2, ez + p[1], 12, 4, 12, 2, 6, 2, A_NEAR_DISTANCE, bytes, next));
        p = at(fx, fz, rx, rz, A_MID_DISTANCE, A_MID_BEARING);
        objects.add(cube("A cube 1.5 km", false, ex + p[0], ey + 40, ez + p[1], 12, 4, 12, 8, 24, 8, A_MID_DISTANCE, bytes, next));
        p = at(fx, fz, rx, rz, A_FAR_DISTANCE, 0);
        objects.add(cube("A cube 20 km", false, ex + p[0], A_FAR_CENTRE_Y - 24 * 16 / 2.0, ez + p[1],
                48, 16, 48, 8, 24, 8, A_FAR_DISTANCE, bytes, next));
        p = at(fx, fz, rx, rz, RIM_DISTANCE, RIM_BEARING);
        objects.add(cube("B rim cube 24 m", true, ex + p[0], ey - 1.5, ez + p[1], 2, 2, 2, 4, 4, 4, RIM_DISTANCE, bytes, next));

        p = at(fx, fz, rx, rz, SPHERE_DISTANCE, SPHERE_BEARING);
        double sx = ex + p[0], sy = ey + 50, sz = ez + p[1];
        double half = LAYER_TEXELS * LAYER_BLOCKS_PER_TEXEL / 2;
        double ox = sx - half, oz = sz - half;
        return new CloudProbeScene(bytes.toByteArray(), List.copyOf(objects), sx, sy, sz, ox, oz,
                sphereLayerMap(sx, sy, sz, ox, oz), ex, ey, ez, yaw);
    }

    /** The horizontal offset at a distance and a bearing (degrees, positive to the player's right) from the look. */
    private static double[] at(double fx, double fz, double rx, double rz, double distance, double bearingDeg) {
        double b = Math.toRadians(bearingDeg);
        double c = Math.cos(b) * distance, s = Math.sin(b) * distance;
        return new double[] {fx * c + rx * s, fz * c + rz * s};
    }

    /**
     * A box of {@code nx * ny * nz} cells whose centre is horizontally at ({@code cx}, {@code cz}) and whose base is at
     * {@code baseY}: only its outer faces, coloured with vanilla's face factors on white.
     */
    private static ProbeObject cube(String name, boolean rim, double cx, double baseY, double cz,
                                    float cellX, float cellY, float cellZ, int nx, int ny, int nz, double distance,
                                    ByteArrayOutputStream out, int[] next) {
        PackedFace.Builder b = new PackedFace.Builder();
        int thin = rim ? PackedFace.MAX_THIN : 0;
        for (int x = 0; x < nx; x++) {
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    if (y == 0) face(b, x, y, z, TileTransform.DOWN, rim, thin);
                    if (y == ny - 1) face(b, x, y, z, TileTransform.UP, rim, thin);
                    if (z == 0) face(b, x, y, z, TileTransform.NORTH, rim, thin);
                    if (z == nz - 1) face(b, x, y, z, TileTransform.SOUTH, rim, thin);
                    if (x == 0) face(b, x, y, z, TileTransform.WEST, rim, thin);
                    if (x == nx - 1) face(b, x, y, z, TileTransform.EAST, rim, thin);
                }
            }
        }
        PackedFace.Packed packed = b.pack();
        int first = next[0];
        int[] start = new int[7];
        for (int d = 0; d < 6; d++) {
            start[d] = first + packed.firstFace(d);
        }
        start[6] = first + packed.faces();
        out.writeBytes(packed.bytes());
        next[0] = start[6];
        double ox = cx - nx * (double) cellX / 2, oz = cz - nz * (double) cellZ / 2;
        return new ProbeObject(name, rim, ox, baseY, oz, cellX, cellY, cellZ, nx, ny, nz, first, start, distance);
    }

    private static void face(PackedFace.Builder b, int x, int y, int z, int direction, boolean rim, int thin) {
        double f = CloudPalette.faceFactor(direction);
        b.add(x, y, z, direction, rim, thin, FaceLightTerms.pack(f, 0, 0));
    }

    /**
     * The sphere as the march's layer map: per texel, the chord of the sphere through the texel's centre column as
     * base and top Y, cover 1 and type cumulus; texels outside the sphere (all edge texels included, so a clamped
     * lookup past the map is empty) are zero. RGBA16F, little-endian half floats, row-major with Z as the row.
     */
    static byte[] sphereLayerMap(double sx, double sy, double sz, double ox, double oz) {
        byte[] out = new byte[LAYER_TEXELS * LAYER_TEXELS * LAYER_CHANNELS * 2];
        for (int j = 0; j < LAYER_TEXELS; j++) {
            for (int i = 0; i < LAYER_TEXELS; i++) {
                double x = ox + (i + 0.5) * LAYER_BLOCKS_PER_TEXEL, z = oz + (j + 0.5) * LAYER_BLOCKS_PER_TEXEL;
                double h2 = (x - sx) * (x - sx) + (z - sz) * (z - sz);
                float base = 0, top = 0, cover = 0, type = 0;
                boolean edge = i == 0 || j == 0 || i == LAYER_TEXELS - 1 || j == LAYER_TEXELS - 1;
                if (!edge && h2 < SPHERE_RADIUS * SPHERE_RADIUS) {
                    double chord = Math.sqrt(SPHERE_RADIUS * SPHERE_RADIUS - h2);
                    base = (float) (sy - chord);
                    top = (float) (sy + chord);
                    cover = 1;
                    type = TYPE_CUMULUS;
                }
                int at = (j * LAYER_TEXELS + i) * LAYER_CHANNELS * 2;
                putHalf(out, at, base);
                putHalf(out, at + 2, top);
                putHalf(out, at + 4, cover);
                putHalf(out, at + 6, type);
            }
        }
        return out;
    }

    private static void putHalf(byte[] out, int at, float value) {
        short h = Float.floatToFloat16(value);
        out[at] = (byte) h;
        out[at + 1] = (byte) (h >>> 8);
    }

    /** Reads one channel of a layer-map texel back as a float (the half the GPU samples). */
    public float layerTexel(int i, int j, int channel) {
        int at = ((j * LAYER_TEXELS + i) * LAYER_CHANNELS + channel) * 2;
        short h = (short) ((layerMap[at] & 255) | (layerMap[at + 1] & 255) << 8);
        return Float.float16ToFloat(h);
    }

    /** All probe faces, packed: one GPU buffer. Shared, not copied. */
    public byte[] faces() {
        return faces;
    }

    public int faceCount() {
        return faces.length / PackedFace.BYTES;
    }

    public List<ProbeObject> objects() {
        return objects;
    }

    public double sphereX() {
        return sphereX;
    }

    public double sphereY() {
        return sphereY;
    }

    public double sphereZ() {
        return sphereZ;
    }

    /** World X and Z of the layer map's texel (0, 0) corner. */
    public double layerOriginX() {
        return layerOriginX;
    }

    public double layerOriginZ() {
        return layerOriginZ;
    }

    /** The sphere layer map, RGBA16F little-endian. Shared, not copied. */
    public byte[] layerMap() {
        return layerMap;
    }

    public double anchorX() {
        return anchorX;
    }

    public double anchorY() {
        return anchorY;
    }

    public double anchorZ() {
        return anchorZ;
    }

    public double yawDeg() {
        return yawDeg;
    }
}
