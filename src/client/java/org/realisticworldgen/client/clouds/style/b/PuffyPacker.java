package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.style.a.StyleAMesher;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Turns a voxelised style B object (a sky tile's cumulus or decks, or one storm) into the GPU's packed faces
 * (CLOUD-RENDERER.md 2.1 and 2.3, task CR15): solid voxels into the body mesh, translucent rim voxels into the rim mesh, every
 * face lit by {@link PuffyLight} with its 4-bit thinness toward the light for the shader's silver lining.
 *
 * <p><b>One grid.</b> The voxeliser must have been built with one voxel size for every tile
 * ({@link PuffyVoxeliser#PuffyVoxeliser(java.util.List, double, double, double, int)}): a {@link PackedFace} carries no
 * size, so the object's model matrix scales every cell by the same {@code v}. Voxel corners lie on multiples of {@code v} in
 * the caller's frame (tiles start at multiples of 64, and {@code v} divides 64), so cell indices are exact integers, with no
 * rounding: cell {@code (i, l, k)} spans {@code origin + (i, l, k)·v} to one more.
 *
 * <p><b>Faces.</b> The voxeliser's own culling decides which faces exist ({@link PuffyVoxeliser#emits}: a solid face toward
 * anything but solid, a rim face toward empty only, a neighbour in a tile of another size counted as empty). Its face order
 * (+X, −X, +Y, −Y, +Z, −Z) maps to the vanilla directions of {@code rwg_cloud_mesh.vsh} (east, west, up, down, south, north),
 * whose corner table puts a face of direction DOWN at the cell's bottom, UP at its top, NORTH at its low Z, SOUTH at its high
 * Z, WEST at its low X and EAST at its high X. Faces are not culled toward the camera here: the GPU culls back faces, and
 * the direction ranges skip the far sides.
 *
 * <p><b>Light.</b> Each voxel's sun and up lengths are marched once, on its first emitted face, through the voxeliser's own
 * occupancy, toward the key light the shader also uses ({@link CloudFrameValues#keyLightDirection}), with the palette of
 * {@link PuffyLight#palette} for the sun's elevation and the rain at the camera.
 *
 * <p>A cell index outside the 10-bit X and Z or 12-bit Y range drops that face and is counted ({@link Result#outOfRange}),
 * never thrown on. Pure: {@code java.*} and the cloud classes only. Single-threaded (the worker's).
 */
public final class PuffyPacker {
    private PuffyPacker() {}

    /** The vanilla direction of each voxeliser face, in {@link PuffyVoxeliser#DX} order: +X east, −X west, +Y up, −Y down,
     *  +Z south, −Z north. */
    static final int[] DIRECTION = {CloudPalette.FACE_EAST, CloudPalette.FACE_WEST, CloudPalette.FACE_UP,
            CloudPalette.FACE_DOWN, CloudPalette.FACE_SOUTH, CloudPalette.FACE_NORTH};

    /**
     * The light of one build: the unit direction toward the key light (the bake marches the sun's transmittance along it, so
     * {@link #at} gives the 4-degree-step direction of {@link StyleAMesher.Frame}) and the palette. CM-6: the palette is no
     * longer baked into the faces (the frame uniform carries the colours); it stays for the CPU previews and the tests.
     */
    public record Light(double[] dir, PuffyLight.Palette palette) {
        /**
         * The light at a planet day time in ticks and a rain intensity at the camera (0 to 1): the shader's key-light
         * direction (sun, or moon once the sun is below {@link CloudFrameValues#MOON_BELOW_DEG}), and B's colour keyframes for
         * the sun's elevation.
         */
        public static Light at(double dayTime, double rain) {
            double t = Double.isFinite(dayTime) ? dayTime : 6000;
            StyleAMesher.Frame f = StyleAMesher.Frame.at(t, 0, 0, 0, 0);
            return new Light(new double[] {f.keyX(), f.keyY(), f.keyZ()},
                    PuffyLight.palette(CloudPalette.sunElevationDeg(t), Double.isNaN(rain) ? 0 : rain));
        }
    }

    /**
     * One packed object. {@code body} holds the solid faces and {@code rim} the translucent shell, each sorted into the six
     * direction ranges. {@code originX, originY, originZ} is the corner of cell (0, 0, 0) in the caller's frame and {@code size}
     * the voxel size; the box {@code min..max} (cells, max exclusive) bounds both meshes. An empty object has a zero box.
     */
    public record Result(PackedFace.Packed body, PackedFace.Packed rim, int bodyFaces, int rimFaces, double originX,
                         double originY, double originZ, int size, long minX, long minY, long minZ, long maxX, long maxY,
                         long maxZ, long outOfRange) {
        public boolean empty() {
            return bodyFaces + rimFaces == 0;
        }

        public int faces() {
            return bodyFaces + rimFaces;
        }
    }

    /**
     * Packs every face of a voxelised object. {@code originY} fixes the grid's bottom (a storm's drawn base, a multiple of the
     * voxel size); NaN puts it at the lowest occupied voxel. The X and Z origin is always the lowest occupied voxel's corner.
     */
    public static Result pack(PuffyVoxeliser vox, Light light, double originY) {
        return pack(vox, light, originY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
    }

    /** Partition after voxelisation so the base seam still culls internal faces and shares the same lighting. */
    static Result pack(PuffyVoxeliser vox, Light light, double originY, double bottom, double top) {
        int size = 0;
        long lo0 = Long.MAX_VALUE, lo1 = Long.MAX_VALUE, lo2 = Long.MAX_VALUE;
        // First pass: the grid's size and its lowest occupied cell, so the indices of the second pass start at 0.
        for (PuffyVoxeliser.Tile t : vox.tiles()) {
            if (t.state == null) {
                continue;
            }
            int per = PuffyVoxeliser.TILE / t.size;
            for (int j = 0; j < t.layers; j++) {
                double floor = t.firstY + j * t.size;
                if (floor < bottom || floor >= top) continue;
                for (int k = 0; k < t.columns; k++) {
                    for (int i = 0; i < t.columns; i++) {
                        if (t.state[t.idx(i, j, k)] == PuffyVoxeliser.EMPTY) {
                            continue;
                        }
                        size = t.size;
                        lo0 = Math.min(lo0, (long) t.tx * per + i);
                        lo1 = Math.min(lo1, Math.floorDiv(t.firstY, t.size) + (long) j);
                        lo2 = Math.min(lo2, (long) t.tz * per + k);
                    }
                }
            }
        }
        PackedFace.Builder body = new PackedFace.Builder(), rim = new PackedFace.Builder();
        if (size == 0) {
            return new Result(body.pack(), rim.pack(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        if (Double.isFinite(originY)) {
            lo1 = (long) Math.floor(originY / size + 1e-9);
        }
        double[] dir = light == null ? new double[] {0, 1, 0} : light.dir();
        Map<PuffyShapes.Shape, PuffyLight.Material> materials = new IdentityHashMap<>();
        long[] box = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
        long outside = 0;
        for (PuffyVoxeliser.Tile t : vox.tiles()) {
            if (t.state == null || t.size != size) {
                // A voxeliser built with one size has none of another; a stray tile is skipped whole and counted.
                outside += t.state == null ? 0 : t.capacity();
                continue;
            }
            int v = t.size, per = PuffyVoxeliser.TILE / v;
            double x0 = t.tx * (double) PuffyVoxeliser.TILE, z0 = t.tz * (double) PuffyVoxeliser.TILE;
            for (int j = 0; j < t.layers; j++) {
                double floor = t.firstY + j * t.size;
                if (floor < bottom || floor >= top) continue;
                for (int k = 0; k < t.columns; k++) {
                    for (int i = 0; i < t.columns; i++) {
                        int id = t.idx(i, j, k);
                        byte st = t.state[id];
                        if (st == PuffyVoxeliser.EMPTY) {
                            continue;
                        }
                        double x = x0 + (i + 0.5) * v, y = t.firstY + (j + 0.5) * v, z = z0 + (k + 0.5) * v;
                        long ci = (long) t.tx * per + i - lo0, cl = Math.floorDiv(t.firstY, v) + (long) j - lo1;
                        long ck = (long) t.tz * per + k - lo2;
                        PuffyLight.Lengths lengths = null;
                        PuffyLight.Material material = null;
                        for (int f = 0; f < 6; f++) {
                            byte ns = vox.rawFilled(x + PuffyVoxeliser.DX[f] * v, y + PuffyVoxeliser.DY[f] * v,
                                    z + PuffyVoxeliser.DZ[f] * v, v);
                            if (!PuffyVoxeliser.emits(st, ns)) {
                                continue;
                            }
                            if (ci < 0 || ci > PackedFace.MAX_CELL_X || ck < 0 || ck > PackedFace.MAX_CELL_Z || cl < 0
                                    || cl > PackedFace.MAX_CELL_Y) {
                                outside++;
                                continue;
                            }
                            if (lengths == null) {
                                PuffyShapes.Shape owner = t.shapes.get(t.owner[id]);
                                // A storm's tower and anvil boxes light as the one storm they are.
                                PuffyShapes.Shape whole = owner instanceof PuffyStormParts.Clip clip ? clip.whole : owner;
                                material = materials.computeIfAbsent(whole, PuffyLight.Material::of);
                                lengths = PuffyLight.lengths(vox::stateAt, material, dir, x, y, z, v);
                            }
                            PuffyLight.FaceLight lit = PuffyLight.faceLight(vox::stateAt, material, lengths, x, y,
                                    z, v, f);
                            boolean isRim = st == PuffyVoxeliser.RIM;
                            (isRim ? rim : body).add((int) ci, (int) cl, (int) ck, DIRECTION[f], isRim, lit.thin(),
                                    lit.rgb());
                            box[0] = Math.min(box[0], ci);
                            box[1] = Math.min(box[1], cl);
                            box[2] = Math.min(box[2], ck);
                            box[3] = Math.max(box[3], ci + 1);
                            box[4] = Math.max(box[4], cl + 1);
                            box[5] = Math.max(box[5], ck + 1);
                        }
                    }
                }
            }
        }
        int bodyFaces = body.size(), rimFaces = rim.size();
        if (bodyFaces + rimFaces == 0) {
            box = new long[6];
        }
        return new Result(body.pack(), rim.pack(), bodyFaces, rimFaces, lo0 * (double) size, lo1 * (double) size,
                lo2 * (double) size, size, box[0], box[1], box[2], box[3], box[4], box[5], outside);
    }
}
