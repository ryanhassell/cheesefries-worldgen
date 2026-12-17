package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.HazeModel;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;

import java.util.ArrayList;
import java.util.List;

/**
 * CR17: builds the inputs of {@link SoftMarchReference} from a shared scene (S1 to S6 of scenes.md) through the same
 * {@link CloudSource} and {@link CumulusField} placement the other styles use: the path the game takes. The layer map
 * window is 16,384 blocks square, centred on the camera; the cloud records are the game's grid of 140 cells of 180
 * blocks, aligned to cloud space ({@link #recordOrigin}) and starting at or just below the window origin, each cloud
 * seeded by its {@link CumulusInstance#id()}.
 *
 * <p>This is not the CR17 parity scene. The style C reference places its own cloud set on its own grid, and
 * {@link SoftMarchParityScene} packs that one; the shader is the same for both.
 *
 * <p>Pure: {@code java.*} and the cloud source only. The camera matrix follows the reference's {@code setupCamera}
 * (70 degree vertical field) and the frame its {@code setupLight} ({@link SoftMarchParityScene#frame}).
 */
public final class SoftMarchScene {
    /** Half the layer-map window in blocks: the window is 256 texels of 64 blocks, centred on the camera. */
    public static final double WINDOW_HALF_BLOCKS = SoftFieldPack.HALF_TEXELS * SoftFieldPack.BLOCKS_PER_TEXEL / 2;
    /** The cloud record window spans this many blocks from the same origin. */
    public static final double INSTANCE_SPAN_BLOCKS = SoftCloudRecords.GAME_SIDE * CumulusField.CELL;
    /** Haze quantisation: the design's 1/32 snap of the aerial haze (2.5), as {@code FarParams.w}. */
    public static final double HAZE_QUANTUM = 1.0 / HazeModel.SNAP_STEPS;
    /** Vertical field of view of the reference camera, in degrees (the tangent is taken from this). */
    public static final double VERTICAL_FOV_DEG = 70;
    /** Deck seeds of the fixture scenes, low and mid slab. */
    public static final long DECK_SEED_LOW = 0x0D0EL;
    public static final long DECK_SEED_MID = 0x3D1DL;

    private SoftMarchScene() {}

    /** The packed fields of one window, and what the packing did to them. */
    public static final class Packed {
        public final short[] layers;
        public final SoftCloudRecords.Grid records;
        public final float[] bubbles;
        public final float[] storms;
        public final byte[] noise;
        public final double originX, originZ;
        /** Cumulus instances the window kept, and the number dropped (outside the window or lost to a neighbour). */
        public final int instanceCount, instancesDropped;

        Packed(short[] layers, SoftCloudRecords.Grid records, float[] bubbles, float[] storms, byte[] noise,
               double originX, double originZ, int instanceCount, int instancesDropped) {
            this.layers = layers;
            this.records = records;
            this.bubbles = bubbles;
            this.storms = storms;
            this.noise = noise;
            this.originX = originX;
            this.originZ = originZ;
            this.instanceCount = instanceCount;
            this.instancesDropped = instancesDropped;
        }

        /** The mirror's view of these fields. */
        public SoftMarchReference.Fields fields() {
            return new SoftMarchReference.Fields(layers, records, bubbles, storms, noise);
        }
    }

    /**
     * Packs the layer map, the cloud records and the noise atlas for the window around ({@code camX}, {@code camZ}).
     * The instances come from {@link CumulusField} (the same placement every style uses) with the given drift and the
     * source's tick. The storm textures are left empty: the fixture's storms are packed by the backend (CR18).
     */
    public static Packed pack(CloudSource source, double groundY, double camX, double camZ, long seed, double tick,
                              double driftX, double driftZ) {
        double ox = Math.floor(camX - WINDOW_HALF_BLOCKS);
        double oz = Math.floor(camZ - WINDOW_HALF_BLOCKS);
        double ground = Double.isFinite(groundY) ? groundY : HazeModel.SEA_LEVEL_Y;
        short[] layers = SoftFieldPack.newLayerMap();
        SoftFieldPack.packLayers(source, ground, ox, oz, layers);
        // The record grid lives in cloud space: its cells are CumulusField's cells shifted by the drift, so each
        // cloud-space cell maps to exactly one record cell and no two clouds ever share one, at any drift and camera.
        // It starts at or just below the layer window's origin and spans INSTANCE_SPAN_BLOCKS, which covers the window.
        double gx0 = recordOrigin(ox, driftX);
        double gz0 = recordOrigin(oz, driftZ);
        List<CumulusInstance> list = new ArrayList<>();
        new CumulusField(seed).collect(source, ground, gx0 - driftX, gz0 - driftZ, gx0 - driftX + INSTANCE_SPAN_BLOCKS,
                gz0 - driftZ + INSTANCE_SPAN_BLOCKS, driftX, driftZ, tick, list);
        SoftCloudRecords.Grid grid = SoftCloudRecords.newGrid(gx0, gz0, CumulusField.CELL, SoftCloudRecords.GAME_SIDE);
        int dropped = SoftCloudRecords.packInstances(list, grid);
        int kept = list.size() - dropped;
        return new Packed(layers, grid, SoftFieldPack.newBubbleTexture(), SoftStormPack.newStormTexture(),
                SoftNoiseAtlas.generate(seed), ox, oz, Math.max(0, kept), dropped);
    }

    /**
     * The world origin of the record grid along one axis, aligned to cloud space: {@code drift + CELL * floor((windowOrigin
     * - drift) / CELL)}. It is the largest cloud-space cell boundary (in world coordinates) at or below
     * {@code windowOrigin}, so it lies in {@code (windowOrigin - CELL, windowOrigin]}. A non-finite input gives
     * {@code windowOrigin} (or 0).
     *
     * <p>CR18 must keep this alignment (see {@code CloudMarchFieldUniform}): the shader's record lookup reads the grid's
     * origin from the same uniform, so packer and lookup agree only while the packer uses this origin.
     */
    public static double recordOrigin(double windowOrigin, double drift) {
        if (!Double.isFinite(windowOrigin)) {
            return 0;
        }
        if (!Double.isFinite(drift)) {
            return windowOrigin;
        }
        return drift + CumulusField.CELL * Math.floor((windowOrigin - drift) / CumulusField.CELL);
    }

    /**
     * The shader's {@code CloudMarch.InvViewProj} for a camera facing ({@code facingX}, {@code facingZ}) and pitch: clip
     * (x, y) maps to the camera-relative far point {@code f + sx r + sy u}, as the reference ray does, in column-major order.
     */
    public static double[] invViewProj(double facingX, double facingZ, double pitchDeg, int width, int height) {
        double[] fw = forward(facingX, facingZ, pitchDeg);
        double[] r = right(fw);
        double[] u = up(fw, r);
        double tanHalf = Math.tan(Math.toRadians(VERTICAL_FOV_DEG / 2));
        double aspect = (double) width / height;
        double[] m = new double[16];
        // Column 0: right scaled by the horizontal half extent (per unit of clip x).
        m[0] = r[0] * tanHalf * aspect;
        m[1] = r[1] * tanHalf * aspect;
        m[2] = r[2] * tanHalf * aspect;
        // Column 1: up scaled by the vertical half extent (per unit of clip y).
        m[4] = u[0] * tanHalf;
        m[5] = u[1] * tanHalf;
        m[6] = u[2] * tanHalf;
        // Column 3: the forward axis and the homogeneous 1.
        m[12] = fw[0];
        m[13] = fw[1];
        m[14] = fw[2];
        m[15] = 1;
        return m;
    }

    /** The camera of a scene: eye, the matrix, and the layer origin of {@code packed}. */
    public static SoftMarchReference.Camera camera(double eyeX, double eyeY, double eyeZ, double facingX, double facingZ,
                                                   double pitchDeg, int width, int height, Packed packed) {
        SoftMarchReference.Camera c = new SoftMarchReference.Camera();
        c.x = eyeX;
        c.y = eyeY;
        c.z = eyeZ;
        System.arraycopy(invViewProj(facingX, facingZ, pitchDeg, width, height), 0, c.invViewProj, 0, 16);
        c.originX = packed.originX;
        c.originZ = packed.originZ;
        c.blocksPerTexel = SoftFieldPack.BLOCKS_PER_TEXEL;
        return c;
    }

    /**
     * The frame of a fixture scene: the reference's light and sky for the day tick and rain ({@link SoftMarchParityScene#frame}),
     * the scene's haze with the design's quantisation, and a field slab from the cloud floor to the physics ceiling (the
     * backend narrows it to the packed layers).
     */
    public static SoftMarchReference.Frame frame(int dayTick, double rainLevel, double hazeBeta, double cameraY) {
        SoftMarchReference.Frame fr = SoftMarchParityScene.frame(dayTick, rainLevel);
        fr.hazeInvLength = hazeBeta;
        fr.hazeHeight = 160;
        fr.hazeCameraY = cameraY;
        fr.hazeGroundY = HazeModel.SEA_LEVEL_Y;
        fr.whiteout = 0;
        fr.hazeQuantum = HAZE_QUANTUM;
        fr.bands = 9;
        fr.slabLowest = HazeModel.SEA_LEVEL_Y;
        fr.fieldYMin = HazeModel.SEA_LEVEL_Y;
        fr.fieldYMax = 1300;
        fr.deckSeedLow = DECK_SEED_LOW;
        fr.deckSeedMid = DECK_SEED_MID;
        return fr;
    }

    /** The mirror of one shared scene at a picture size, with the packed fields and the reference camera. */
    public static SoftMarchReference reference(SceneFixtureSource.Scene scene, int width, int height, int stepCap,
                                               long seed) {
        SceneFixtureSource source = new SceneFixtureSource(scene);
        double eyeX = 0;
        double eyeZ = 0;
        Packed packed = pack(source, scene.groundY, eyeX, eyeZ, seed, scene.dayTick, 0, 0);
        double rain = scene.column.rate() > 0 ? 0.75 : 0;
        double beta = scene.column.rate() > 0 ? 1.0 / 1500 : 1.0 / 15000;
        SoftMarchReference.Frame fr = frame(scene.dayTick, rain, beta, scene.eyeY);
        fr.stepCap = stepCap;
        fr.groundShade = scene.column.rate() > 0 ? 1 : scene.column.cloudCu();
        SoftMarchReference.Camera cam = camera(eyeX, scene.eyeY, eyeZ, scene.facingX, scene.facingZ, scene.pitchDeg,
                width, height, packed);
        return new SoftMarchReference(packed.fields(), fr, cam, width, height);
    }

    // ---------------------------------------------------------------------------------------------- helpers ---

    static double[] forward(double facingX, double facingZ, double pitchDeg) {
        double yl = Math.hypot(facingX, facingZ);
        if (!(yl > 0)) {
            facingX = 0;
            facingZ = -1;
            yl = 1;
        }
        double p = Math.toRadians(pitchDeg);
        return new double[]{facingX / yl * Math.cos(p), Math.sin(p), facingZ / yl * Math.cos(p)};
    }

    static double[] right(double[] fw) {
        double rx = -fw[2];
        double rz = fw[0];
        double rl = Math.sqrt(rx * rx + rz * rz);
        if (!(rl > 0)) {
            return new double[]{1, 0, 0};
        }
        return new double[]{rx / rl, 0, rz / rl};
    }

    static double[] up(double[] fw, double[] r) {
        // up = right x forward
        return new double[]{r[1] * fw[2] - r[2] * fw[1], r[2] * fw[0] - r[0] * fw[2], r[0] * fw[1] - r[1] * fw[0]};
    }
}
