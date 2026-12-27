package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.FarStormScale;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.HazeModel;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.RainShaft;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.gpu.CloudMarchUniform;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * CR18: style C's game path, pure. It turns the shared cloud scene ({@link CloudSource}, {@link CumulusField},
 * {@link StormVolume}, {@link RainShaft}) into the march's fields and uniforms, the way {@code StyleCBackend} uploads them,
 * so every rule here is tested without the game and the pictures are drawn by {@link SoftMarchReference} through the same
 * numbers.
 *
 * <h2>Frames of reference</h2>
 * The shader works in the <b>camera frame</b>: world minus {@code (offX, 0, offZ)}, the camera floored to multiples of
 * 65,536 blocks ({@link #frameOffset}), so every position it sees is below about 92,000 in magnitude. The CPU computes
 * every origin in double precision and subtracts the offset before the cast to float: the layer window
 * ({@code FieldOrigin}), the record grid ({@code RecordGrid}, through {@code CloudMarchFieldUniform.fill}), the voxel
 * anchor and the camera ({@code AnchorPos}, {@code CameraLocal}), and the storms (packed in the camera frame every frame).
 * In game mode every noise is relative to its own object (see {@link SoftMarchReference.Frame#game}), so nothing changes
 * when the camera crosses a frame boundary. The decks' texture noise has no object: it is exactly periodic on
 * {@link #DECK_PERIOD} blocks in X and Z ({@link SoftMarchReference#deckDensityGame}), and the shader samples it at the
 * point in the camera frame plus {@link #deckNoiseShift}: the frame offset minus the mid group's drift, computed in
 * double precision and wrapped on that period. The sum is the world point minus the drift modulo the period, so neither
 * a drift wrap nor a frame crossing changes the deck's texture, and the uniform stays below two periods forever.
 *
 * <h2>Window policy</h2>
 * <ul>
 *   <li><b>Layer window</b> ({@link #layerOrigin}): 256 texels of 64 blocks around the camera, its origin on the 64-block
 *       texel grid of the low group's cloud space, so a cloud-space column always lands in the same texel: a drifting
 *       cumulus reads the same cover from pack to pack, and the window never crawls as it follows the camera. The frames
 *       move it with the drift since its pack. It is repacked every {@link #PACK_TICKS} ticks; its last 15% fade the
 *       decks continuously.</li>
 *   <li><b>Record grid</b> ({@link #recordOrigin}): 140 cells of 180 blocks, aligned to cloud space (CR17's rule) and
 *       <b>centred</b> on the camera to within one cell: the cell boundary at or below {@code camera - 12,600}. CR17's
 *       origin started at the layer window's origin, so the grid ran about 8,200 blocks behind the camera and 17,000
 *       ahead. Between packs the grid moves with the low group's drift ({@code recordShift}).</li>
 *   <li><b>Field range</b>: cumulus are written only within the fair-field range (design 1.4, {@code 64 · Cloud
 *       Distance}), capped at {@link #MAX_FIELD_RANGE} (the layer window the cumulus are placed from), and step down
 *       in thirds over its last 15% ({@link SoftCloudRecords#packGame}). Storms are drawn to 26 km and step down from
 *       24 km ({@link #stormHiddenSteps}).</li>
 * </ul>
 *
 * <p>Nothing here throws on a numeric range: bad inputs are replaced and counted ({@link #clampedInputs()}).
 */
public final class StyleCScene {
    /** The camera frame's modulus (CloudMarchUniform.PRECISION). */
    public static final double FRAME = CloudMarchUniform.PRECISION;
    /** The period of the game mode's deck noise, on which the deck shift wraps (a multiple of every deck wavelength). */
    public static final double DECK_PERIOD = SoftMarchReference.DECK_PERIOD;
    /** Ticks between field packs (design 2.4: every 20 ticks). */
    public static final long PACK_TICKS = 20;
    /** Half the record grid's span. */
    public static final double RECORD_HALF_SPAN = SoftMarchScene.INSTANCE_SPAN_BLOCKS / 2;
    /**
     * The fair-field range is capped here: cumulus are placed from the captured layer window (its half width, 8,192
     * blocks, the default Cloud Distance's range), less a margin for the camera's motion between packs.
     */
    public static final double MAX_FIELD_RANGE = SoftMarchScene.WINDOW_HALF_BLOCKS - 256;
    /** Storms: the cell list radius, and the stepped dissolve (design 1.7). */
    public static final double STORM_RANGE = 26_000, STORM_FADE_START = 24_000;
    /** The fixture's deck seeds: one per slab, as CR17. */
    public static final long DECK_SEED_LOW = SoftMarchScene.DECK_SEED_LOW, DECK_SEED_MID = SoftMarchScene.DECK_SEED_MID;
    /** Margins of the march's vertical slab around what the fields hold: the deck's ragged base and top, the voxels. */
    static final double SLAB_MARGIN_BELOW = 40, SLAB_MARGIN_ABOVE = 140;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private StyleCScene() {}

    /** The camera frame's offset along one axis: the coordinate floored to a multiple of {@link #FRAME}. */
    public static double frameOffset(double world) {
        if (!Double.isFinite(world)) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        return Math.floor(world / FRAME) * FRAME;
    }

    /**
     * The layer window's origin along one axis: on the 64-block texel grid <b>of cloud space</b> (the low group's
     * {@code drift}), the window centred on the camera. A column of cloud space always lands in the same texel, so a
     * drifting cloud reads the same cover from one pack to the next (its growth never jumps at a texel edge) and the
     * decks drift with the clouds; the frames move the window by the drift since its pack, as they move the records.
     */
    public static double layerOrigin(double camera, double drift) {
        if (!Double.isFinite(camera)) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        double d = Double.isFinite(drift) ? drift : 0;
        double b = SoftFieldPack.BLOCKS_PER_TEXEL;
        return d + b * Math.floor((camera - d - SoftMarchScene.WINDOW_HALF_BLOCKS) / b);
    }

    /** The record grid's origin along one axis: cloud-space aligned (CR17), centred on the camera to within a cell. */
    public static double recordOrigin(double camera, double drift) {
        return SoftMarchScene.recordOrigin(camera - RECORD_HALF_SPAN, drift);
    }

    /**
     * The deck noise shift along one axis ({@code DriftAndTier.xy}, {@link SoftMarchReference.Frame#driftX}): the camera
     * frame's offset minus the mid group's drift, wrapped on {@link #DECK_PERIOD} in double precision, plus one period,
     * so it lies in {@code [DECK_PERIOD, 2 DECK_PERIOD)} and a camera-frame point plus it is never negative. The deck
     * noise sees the world point minus the drift, modulo its period. A non-finite input counts as 0 (counted).
     */
    public static double deckNoiseShift(double drift, double camera) {
        double d = finite(drift, 0);
        double off = frameOffset(camera);
        double s = off - d;
        double w = s - DECK_PERIOD * Math.floor(s / DECK_PERIOD);
        if (!(w >= 0 && w < DECK_PERIOD)) {
            w = 0;
        }
        return w + DECK_PERIOD;
    }

    /** The first-data ramp as the march's density scale, stepped in thirds (design 1.9, "global density scale"). */
    public static double densityScale(double intro) {
        if (!(intro > 0)) {
            return 0;
        }
        return Math.max(0, Math.min(3, Math.ceil(Math.min(1, intro) * 3 - 1e-9))) / 3;
    }

    // ---------------------------------------------------------------------------------------------- the pack ---

    /** One worker pack: the layer map and the record grid of one window, and the cells the frames draw as storms. */
    public static final class Pack {
        public final short[] layers;
        public final SoftCloudRecords.Grid records;
        /** World XZ of layer texel (0, 0). */
        public final double layerOriginX, layerOriginZ;
        /** The low group's drift the records were placed with (the frames shift the grid by the drift since). */
        public final double driftX, driftZ;
        /** The source tick of the pack (storms are moved from here by their velocity). */
        public final double tick;
        /** The camera the window was centred on, and the ground under it. */
        public final double cameraX, cameraZ, groundY;
        /** Rain intensity at the camera at capture, 0 to 1 (the sky model's rain darkening). */
        public final double rain;
        /** The cells within {@link #STORM_RANGE}, nearest first. */
        public final List<CloudCell> cells;
        /** Lowest base and highest top of the packed cumulus and decks (NaN when there is none). */
        public final double fieldLow, fieldHigh;
        /** The decks' and the cumulus' own vertical extents (NaN when there is none). */
        public final double deckLow, deckHigh, cumulusLow, cumulusHigh;
        /** The widest voxel a near-flagged empty cell may be skipped at ({@link SoftCloudRecords#nearSkipWidth}). */
        public final double nearSkipWidth;
        /** Share of the sky over the camera that shades the ground (the bounce light's dimming). */
        public final double groundShade;
        /** Record statistics and skippable cells. */
        public final SoftCloudRecords.GamePack stats;
        public final int skippable;
        public final long sourceId;
        /** Worker-only, seeded calibration. Holds no capture, level, tier history or previous pack. */
        private final CumulusField field;

        Pack(short[] layers, SoftCloudRecords.Grid records, double layerOriginX, double layerOriginZ, double driftX,
             double driftZ, double tick, double cameraX, double cameraZ, double groundY, List<CloudCell> cells,
             double fieldLow, double fieldHigh, double groundShade, SoftCloudRecords.GamePack stats, int skippable,
             long sourceId, double rain, double deckLow, double deckHigh, double cumulusLow, double cumulusHigh,
             CumulusField field) {
            this.field = field;
            this.rain = rain;
            this.deckLow = deckLow;
            this.deckHigh = deckHigh;
            this.cumulusLow = cumulusLow;
            this.cumulusHigh = cumulusHigh;
            this.nearSkipWidth = SoftCloudRecords.nearSkipWidth(records);
            this.layers = layers;
            this.records = records;
            this.layerOriginX = layerOriginX;
            this.layerOriginZ = layerOriginZ;
            this.driftX = driftX;
            this.driftZ = driftZ;
            this.tick = tick;
            this.cameraX = cameraX;
            this.cameraZ = cameraZ;
            this.groundY = groundY;
            this.cells = cells;
            this.fieldLow = fieldLow;
            this.fieldHigh = fieldHigh;
            this.groundShade = groundShade;
            this.stats = stats;
            this.skippable = skippable;
            this.sourceId = sourceId;
        }
    }

    /**
     * What the render thread reads from the source for one pack (the source is not thread-safe, as for styles A and B,
     * whose {@code SceneSnapshot} is captured the same way): the layer map of the window (one {@link CloudSource#layers}
     * per 64-block texel, CR16's packing), the cells within 26 km, the column over the camera, the ids.
     */
    public static final class Capture {
        public final short[] layers;
        /** The low slab per texel in full floats: base, top, cover, type. */
        public final float[] low;
        public final double layerOriginX, layerOriginZ, cameraX, cameraZ, groundY, tick, groundShade, rain;
        /** CR18 fix round 1: the camera's height (the records' tiers are chosen from their farthest point). */
        public double cameraY;
        /** CR18 fix round 1: the camera the records' tiers are decided for (the capture's own unless set). */
        double tierX = Double.NaN, tierY = Double.NaN, tierZ = Double.NaN;

        /** Decides the records' tiers for another camera than the window's (tests: two windows, one camera). */
        public Capture tiersFrom(double x, double y, double z) {
            tierX = x;
            tierY = y;
            tierZ = z;
            return this;
        }
        public final List<CloudCell> cells;
        public final long sourceId;
        private final long geometrySeed;
        public final boolean ready;

        Capture(short[] layers, float[] low, double layerOriginX, double layerOriginZ, double cameraX, double cameraZ,
                double groundY,
                double tick, double groundShade, double rain, List<CloudCell> cells, long sourceId, long geometrySeed, boolean ready) {
            this.layers = layers;
            this.low = low;
            this.layerOriginX = layerOriginX;
            this.layerOriginZ = layerOriginZ;
            this.cameraX = cameraX;
            this.cameraZ = cameraZ;
            this.groundY = groundY;
            this.tick = tick;
            this.groundShade = groundShade;
            this.rain = rain;
            this.cells = cells;
            this.sourceId = sourceId;
            this.geometrySeed = geometrySeed;
            this.ready = ready;
        }
    }

    /** {@link #capture(CloudSource, double, double, double, double, double, double)} with the eye on the ground. */
    public static Capture capture(CloudSource source, double camX, double camZ, double groundY, double driftX,
                                  double driftZ) {
        return capture(source, camX, (Double.isFinite(groundY) ? groundY : HazeModel.SEA_LEVEL_Y) + EYE, camZ, groundY,
                driftX, driftZ);
    }

    /** An eye's height above the ground, for the callers that give none. */
    static final double EYE = 1.62;

    /** Captures one window from the source (render thread), for a camera at ({@code camX}, {@code camY}, {@code camZ}). */
    public static Capture capture(CloudSource source, double camX, double camY, double camZ, double groundY,
                                  double driftX, double driftZ) {
        Capture cap = captureAt(source, camX, camZ, groundY, driftX, driftZ);
        cap.cameraY = finite(camY, cap.groundY + EYE);
        return cap;
    }

    private static Capture captureAt(CloudSource source, double camX, double camZ, double groundY, double driftX,
                                     double driftZ) {
        SlicedCapture one = new SlicedCapture(source, camX, Double.NaN, camZ, groundY, driftX, driftZ);
        one.step(Long.MAX_VALUE);
        return one.result();
    }

    /**
     * One {@link #capture} spread over several calls (CL-13): {@link #step} does at most about the given time of
     * {@link CloudSource#layers} calls, the capture is {@link #result() available} only when every texel and the cell list
     * are done, and a half capture is never visible. The camera, terrain and cloud-space grid are frozen at construction.
     * Each slice may follow the current drift when reading world columns from the live source.
     */
    public static final class SlicedCapture {
        private final CloudSource source;
        private final GroundSnapshot terrain;
        private final double cx, cz, camY, ground, lox, loz, firstDriftX, firstDriftZ;
        private short[] layers;
        private float[] low;
        private Recording recording;
        private SoftFieldPack.LayerPacker packer;
        private Capture result;
        private int slices;
        private int x0, z0, x1 = SoftFieldPack.HALF_TEXELS, z1 = SoftFieldPack.LAYER_HEIGHT;
        private long maxSliceNanos, totalNanos;

        public SlicedCapture(CloudSource source, double camX, double camY, double camZ, double groundY, double driftX,
                             double driftZ) {
            this(source, camX, camY, camZ, groundY, driftX, driftZ, null);
        }

        /** Freeze the loaded terrain for this capture. Unknown columns use the source's own ground estimate. */
        public SlicedCapture(CloudSource source, double camX, double camY, double camZ, GroundSnapshot terrain,
                             double driftX, double driftZ) {
            this(source, camX, camY, camZ, Double.NaN, driftX, driftZ, terrain == null ? GroundSnapshot.EMPTY : terrain);
        }

        private SlicedCapture(CloudSource source, double camX, double camY, double camZ, double groundY, double driftX,
                              double driftZ, GroundSnapshot terrain) {
            this.source = source;
            this.terrain = terrain;
            this.cx = finite(camX, 0);
            this.cz = finite(camZ, 0);
            if (terrain != null) groundY = terrain.groundY(cx, cz);
            this.ground = Double.isFinite(groundY) ? groundY : HazeModel.SEA_LEVEL_Y;
            this.camY = finite(camY, this.ground + EYE);
            this.firstDriftX = finite(driftX, 0);
            this.firstDriftZ = finite(driftZ, 0);
            this.lox = layerOrigin(cx, firstDriftX);
            this.loz = layerOrigin(cz, firstDriftZ);
        }

        /** Keep the full direct light ray, plus travel, voxel, filtering and settings margins. Air light needs the full map. */
        void restrict(CloudFrameValues values) {
            if (values == null || !(values.fadeEnd > 0) || !Float.isFinite(values.lightX)
                    || !Float.isFinite(values.lightZ)) return;
            double radius = values.fadeEnd + CAPTURE_MARGIN;
            double a = SoftFieldPack.BLOCKS_PER_TEXEL;
            double sx = SoftMarchReference.LIGHT_T_MAX * values.lightX;
            double sz = SoftMarchReference.LIGHT_T_MAX * values.lightZ;
            x0 = Math.max(0, (int) Math.floor((cx - lox - radius + Math.min(0, sx)) / a));
            z0 = Math.max(0, (int) Math.floor((cz - loz - radius + Math.min(0, sz)) / a));
            x1 = Math.min(x1, (int) Math.ceil((cx - lox + radius + Math.max(0, sx)) / a));
            z1 = Math.min(z1, (int) Math.ceil((cz - loz + radius + Math.max(0, sz)) / a));
            // At twilight the key light switches from sun to moon (or back), reversing along X.
            if (Math.abs(values.lightY) < .1) {
                x0 = 0;
                x1 = SoftFieldPack.HALF_TEXELS;
            }
        }

        int texelsTotal() {
            return (x1 - x0) * (z1 - z0);
        }

        static final double CAPTURE_MARGIN = 3 * StyleCBackend.REPACK_BLOCKS;

        /**
         * Works for about {@code budgetNanos} of {@link System#nanoTime} (it stops after the first
         * {@link CloudSource#layers} call that ends past the budget, so it overruns by at most one call; at least one call
         * is always made). {@link Long#MAX_VALUE} runs to the end.
         *
         * @return true once the capture is complete
         */
        public boolean step(long budgetNanos) {
            return step(budgetNanos, firstDriftX, firstDriftZ);
        }

        /** Sample the frozen cloud-space grid at the low layer's current absolute drift. */
        public boolean step(long budgetNanos, double driftX, double driftZ) {
            if (result != null) {
                return true;
            }
            long start = System.nanoTime();
            boolean unlimited = budgetNanos == Long.MAX_VALUE;
            long deadline = unlimited ? Long.MAX_VALUE : start + Math.max(0L, budgetNanos);
            if (packer == null) {
                layers = SoftFieldPack.newLayerMap();
                low = new float[SoftFieldPack.HALF_TEXELS * SoftFieldPack.HALF_TEXELS * 4];
                recording = new Recording(source, lox, loz, low, terrain);
                if (source.live()) recording.shape = new SoftDeckShape(source, lox - firstDriftX, loz - firstDriftZ, cx, cz);
                packer = new SoftFieldPack.LayerPacker(recording, ground, lox, loz, layers,
                        terrain == null ? null : recording::groundAt);
                packer.restrict(x0, z0, x1, z1);
            }
            recording.shiftX = finite(driftX, firstDriftX) - firstDriftX;
            recording.shiftZ = finite(driftZ, firstDriftZ) - firstDriftZ;
            boolean packedBefore = packer.finished();
            if (!packedBefore) {
                packer.run(deadline);
            }
            // The cell list and the camera column are one more unit of work: done in this slice if time remains, and
            // always in the next one (so a zero budget still finishes).
            if (packer.finished() && (unlimited || packedBefore || System.nanoTime() - deadline < 0)) {
                result = finish();
            }
            long took = System.nanoTime() - start;
            slices++;
            totalNanos += took;
            maxSliceNanos = Math.max(maxSliceNanos, took);
            return result != null;
        }

        private Capture finish() {
            List<CloudCell> cells = new ArrayList<>();
            source.cells(cx, cz, STORM_RANGE, cells);
            LayerStack here = new LayerStack();
            double hereGround = terrain == null ? ground : terrain.groundY(cx, cz);
            here.clear(hereGround);
            source.layers(cx, cz, hereGround, here);
            double shade = Math.max(0, Math.min(1, Math.max(finite(here.lowCover, 0), finite(here.midCover, 0))));
            double rain = Math.max(0, Math.min(1, finite(source.rainIntensity(cx, cz), 0)));
            Capture cap = new Capture(layers, low, lox, loz, cx, cz, ground, finite(source.tick(), 0), shade, rain,
                    List.copyOf(cells), source.sourceId(), source.geometrySeed(), source.ready());
            cap.cameraY = camY;
            return cap;
        }

        /** The finished capture, or null while any part is missing. */
        public Capture result() {
            return result;
        }

        public boolean complete() {
            return result != null;
        }

        /** Calls of {@link #step} so far. */
        public int slices() {
            return slices;
        }

        /** The longest {@link #step} so far, in nanoseconds. */
        public long maxSliceNanos() {
            return maxSliceNanos;
        }

        public long totalNanos() {
            return totalNanos;
        }

        /** Texels packed so far (0 to 65,536). */
        public int texelsDone() {
            return packer == null ? 0 : packer.done();
        }
    }

    /** A source that records each texel's low slab (base, top, cover, type) in full floats as the layer map is packed. */
    private static final class Recording extends Delegate {
        private final double ox, oz;
        private final float[] low;
        private final GroundSnapshot terrain;
        private double shiftX, shiftZ;
        private SoftDeckShape shape;

        Recording(CloudSource source, double ox, double oz, float[] low, GroundSnapshot terrain) {
            super(source);
            this.ox = ox;
            this.oz = oz;
            this.low = low;
            this.terrain = terrain;
        }

        private double groundAt(double x, double z) {
            return terrain.groundY(x + shiftX, z + shiftZ);
        }

        @Override
        public void layers(double x, double z, double groundY, LayerStack out) {
            // Only the lookup moves. The packed map and full-precision cumulus grid share the original texel.
            super.layers(x + shiftX, z + shiftZ, groundY, out);
            int tx = SoftFieldPack.texelOf(ox, x);
            int tz = SoftFieldPack.texelOf(oz, z);
            if (tx >= 0 && tz >= 0) {
                int at = (tz * SoftFieldPack.HALF_TEXELS + tx) * 4;
                low[at] = out.lowBaseY;
                low[at + 1] = out.lowTopY;
                low[at + 2] = out.lowCover;
                low[at + 3] = out.lowType;
                // Keep the full-precision cumulus field and the storm records independent of deck relief.
                if (shape != null) shape.apply(tx, tz, x + shiftX, z + shiftZ, out);
            }
        }
    }

    /** A source passing every call to another one. */
    private static class Delegate implements CloudSource {
        private final CloudSource s;

        Delegate(CloudSource s) {
            this.s = s;
        }

        @Override
        public long sourceId() {
            return s.sourceId();
        }

        @Override
        public long geometrySeed() {
            return s.geometrySeed();
        }

        @Override
        public double tick() {
            return s.tick();
        }

        @Override
        public boolean ready() {
            return s.ready();
        }

        @Override
        public void layers(double x, double z, double groundY, LayerStack out) {
            s.layers(x, z, groundY, out);
        }

        @Override
        public void cells(double x, double z, double radius, List<CloudCell> out) {
            s.cells(x, z, radius, out);
        }

        @Override
        public void steeringWind(double x, double z, int layerGroup, double[] outXZ) {
            s.steeringWind(x, z, layerGroup, outXZ);
        }

        @Override
        public float rainIntensity(double x, double z) {
            return s.rainIntensity(x, z);
        }
    }

    /**
     * The captured low slab as a cloud source, for {@link CumulusField} on the worker: a column reads its texel's low
     * slab (base, top, cover and type, in full floats); outside the window there is no cloud. Cumulus placement therefore
     * sees the cover at 64-block resolution on cloud space's texel grid, as style A's tile columns do.
     */
    static final class LayerMapSource implements CloudSource {
        private final float[] low;
        private final double ox, oz;
        private final long id;

        LayerMapSource(float[] low, double ox, double oz, long id) {
            this.low = low;
            this.ox = ox;
            this.oz = oz;
            this.id = id;
        }

        @Override
        public long sourceId() {
            return id;
        }

        @Override
        public double tick() {
            return 0;
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public void layers(double x, double z, double groundY, LayerStack out) {
            out.clear(groundY);
            int tx = SoftFieldPack.texelOf(ox, x);
            int tz = SoftFieldPack.texelOf(oz, z);
            if (tx < 0 || tz < 0) {
                return;
            }
            int at = (tz * SoftFieldPack.HALF_TEXELS + tx) * 4;
            out.lowBaseY = low[at];
            out.lowTopY = low[at + 1];
            out.lowCover = low[at + 2];
            out.lowType = (byte) low[at + 3];
        }

        @Override
        public void cells(double x, double z, double radius, List<CloudCell> out) {
        }

        @Override
        public void steeringWind(double x, double z, int layerGroup, double[] outXZ) {
            outXZ[0] = 0;
            outXZ[1] = 0;
        }

        @Override
        public float rainIntensity(double x, double z) {
            return 0;
        }
    }

    /** {@link #pack(Capture, double, double, double, double)} of a fresh {@link #capture} (tests and previews). */
    public static Pack pack(CloudSource source, double camX, double camZ, double groundY, double driftX, double driftZ,
                            double tick, double fieldRange) {
        return pack(capture(source, camX, camZ, groundY, driftX, driftZ), driftX, driftZ, tick, fieldRange);
    }

    /** A fresh {@link #capture} at a camera height, packed with a tier book (null: every record settled afresh). */
    public static Pack pack(CloudSource source, double camX, double camY, double camZ, double groundY, double driftX,
                            double driftZ, double tick, double fieldRange, StyleCTiers tiers) {
        return pack(capture(source, camX, camY, camZ, groundY, driftX, driftZ), driftX, driftZ, tick, fieldRange, tiers);
    }

    /** {@link #pack(Capture, double, double, double, double, StyleCTiers)} with no tier history. */
    public static Pack pack(Capture cap, double driftX, double driftZ, double tick, double fieldRange) {
        return pack(cap, driftX, driftZ, tick, fieldRange, null);
    }

    /**
     * Packs one window (worker thread, every {@link #PACK_TICKS} ticks) from a capture: the cumulus of
     * {@link CumulusField} (seeded by the geometry seed, as every style is, so switching style keeps every cloud in place)
     * with the low group's drift, fair-cumulus cells as records, the skip flags, and the cells to draw as storms. Each
     * record's voxel tier comes from {@code tiers} (the backend's book, kept across packs on the worker; null decides
     * every record afresh), a hand-over phase lasting one pack ({@link #PACK_TICKS}).
     */
    public static Pack pack(Capture cap, double driftX, double driftZ, double tick, double fieldRange, StyleCTiers tiers) {
        return pack(cap, driftX, driftZ, tick, fieldRange, tiers, null);
    }

    static Pack pack(Capture cap, double driftX, double driftZ, double tick, double fieldRange, StyleCTiers tiers,
                     Pack previous) {
        double cx = cap.cameraX;
        double cz = cap.cameraZ;
        double ground = cap.groundY;
        double dx = finite(driftX, 0);
        double dz = finite(driftZ, 0);
        double t = finite(tick, cap.tick);
        double range = Math.max(0, Math.min(MAX_FIELD_RANGE, finite(fieldRange, 0)));
        long id = cap.sourceId;
        double lox = cap.layerOriginX;
        double loz = cap.layerOriginZ;
        short[] layers = cap.layers;
        double gx0 = recordOrigin(cx, dx);
        double gz0 = recordOrigin(cz, dz);
        List<CumulusInstance> list = new ArrayList<>();
        // Like the tile meshers, reuse only the deterministic field. Re-evaluate the current weather every pack.
        CumulusField field = previous != null && previous.sourceId == id && previous.field.seed() == cap.geometrySeed
                ? previous.field : new CumulusField(cap.geometrySeed);
        field.collect(new LayerMapSource(cap.low, lox, loz, id), ground, gx0 - dx, gz0 - dz,
                gx0 - dx + SoftMarchScene.INSTANCE_SPAN_BLOCKS, gz0 - dz + SoftMarchScene.INSTANCE_SPAN_BLOCKS, dx, dz, t,
                list);
        List<CloudCell> cells = cap.cells;
        List<CloudCell> storms = new ArrayList<>();
        for (CloudCell c : cells) {
            if (c == null) {
                continue;
            }
            if (c.kind() == CloudCell.KIND_FAIR_CUMULUS) {
                // A fair-weather turret cell (the fixtures' hero cloud) is one true-scale cumulus, as style A draws it.
                list.add(new CumulusInstance(c.id(), c.x(), c.z(), c.r(), Math.max(1, c.topY() - c.baseY()), c.baseY(), 1, 0));
            } else {
                storms.add(c);
            }
        }
        storms.sort(Comparator.comparingDouble(c -> Math.hypot(c.x() - cx, c.z() - cz)));
        SoftCloudRecords.Grid grid = SoftCloudRecords.newGrid(gx0, gz0, CumulusField.CELL, SoftCloudRecords.GAME_SIDE);
        // The range fade is the window camera's; the tiers are the tier camera's (the same one unless a test sets it).
        double tx = Double.isNaN(cap.tierX) ? cx : cap.tierX;
        double ty = Double.isNaN(cap.tierY) ? cap.cameraY : cap.tierY;
        double tz = Double.isNaN(cap.tierZ) ? cz : cap.tierZ;
        SoftCloudRecords.GamePack stats = SoftCloudRecords.packGame(list, grid, cx, cz, range);
        SoftCloudRecords.setTiers(list, grid, tx, ty, tz, tiers, t, PACK_TICKS, dx, dz);
        DeckIndex decks = new DeckIndex(layers);
        // An empty-cell jump must not cross the bilinear fringe or a deck still fading from the previous pull.
        DeckIndex old = previous == null || !Double.isFinite(previous.deckLow) ? null : new DeckIndex(previous.layers);
        double pad = (SoftMarchReference.ANCHOR_STEP_XZ + SoftFieldPack.BLOCKS_PER_TEXEL) / 2;
        int skippable = SoftCloudRecords.markSkips(grid, (ix, iz) -> {
            double x = gx0 + ix * CumulusField.CELL, z = gz0 + iz * CumulusField.CELL;
            double end = CumulusField.CELL + pad;
            return decks.near(lox, loz, x - pad, z - pad, x + end, z + end)
                    || old != null && old.near(previous.layerOriginX + dx - previous.driftX,
                    previous.layerOriginZ + dz - previous.driftZ, x - pad, z - pad, x + end, z + end);
        });
        double[] extent = extent(layers, grid);
        return new Pack(layers, grid, lox, loz, dx, dz, t, cx, cz, ground, List.copyOf(storms), extent[0], extent[1],
                cap.groundShade, stats, skippable, id, cap.rain, extent[2], extent[3], extent[4], extent[5], field);
    }

    /**
     * Lowest base and highest top of the decks in the layer map and of the records in the grid: {lowest, highest,
     * deck low, deck high, cumulus low, cumulus high}, NaN where there is none.
     */
    static double[] extent(short[] layers, SoftCloudRecords.Grid grid) {
        double lo = Double.POSITIVE_INFINITY;
        double hi = Double.NEGATIVE_INFINITY;
        for (int tz = 0; tz < SoftFieldPack.LAYER_HEIGHT; tz++) {
            for (int tx = 0; tx < SoftFieldPack.HALF_TEXELS; tx++) {
                for (int half = 0; half < 2; half++) {
                    if (SoftFieldPack.layerValue(layers, half, tx, tz, 3) == SoftFieldPack.TYPE_DECK) {
                        lo = Math.min(lo, SoftFieldPack.layerValue(layers, half, tx, tz, 0));
                        hi = Math.max(hi, SoftFieldPack.layerValue(layers, half, tx, tz, 1));
                    }
                }
            }
        }
        double cuLo = Double.POSITIVE_INFINITY;
        double cuHi = Double.NEGATIVE_INFINITY;
        float[] d = grid.data;
        for (int at = 0; at < d.length; at += SoftCloudRecords.TEXELS * 4) {
            if (d[at + 2] > 0) {
                cuLo = Math.min(cuLo, d[at + 4]);
                cuHi = Math.max(cuHi, d[at + 4] + d[at + 3]);
            }
        }
        double allLo = Math.min(lo, cuLo);
        double allHi = Math.max(hi, cuHi);
        return new double[]{allLo <= allHi ? allLo : Double.NaN, allLo <= allHi ? allHi : Double.NaN,
                lo <= hi ? lo : Double.NaN, lo <= hi ? hi : Double.NaN, cuLo <= cuHi ? cuLo : Double.NaN,
                cuLo <= cuHi ? cuHi : Double.NaN};
    }

    /** Which layer texels hold a deck (either slab), with a summed-area table for box queries. */
    static final class DeckIndex {
        private final int[] sum;
        private static final int N = SoftFieldPack.HALF_TEXELS;

        DeckIndex(short[] layers) {
            sum = new int[(N + 1) * (N + 1)];
            for (int tz = 0; tz < N; tz++) {
                for (int tx = 0; tx < N; tx++) {
                    boolean deck = SoftFieldPack.layerValue(layers, SoftFieldPack.HALF_LOW, tx, tz, 3) == SoftFieldPack.TYPE_DECK
                            || SoftFieldPack.layerValue(layers, SoftFieldPack.HALF_MID, tx, tz, 3) == SoftFieldPack.TYPE_DECK;
                    sum[(tz + 1) * (N + 1) + tx + 1] = (deck ? 1 : 0) + sum[tz * (N + 1) + tx + 1] + sum[(tz + 1) * (N + 1) + tx]
                            - sum[tz * (N + 1) + tx];
                }
            }
        }

        /** Whether any deck texel overlaps the world box {@code [x0, x1] × [z0, z1]} of a window starting at (ox, oz). */
        boolean near(double ox, double oz, double x0, double z0, double x1, double z1) {
            double b = SoftFieldPack.BLOCKS_PER_TEXEL;
            int tx0 = (int) Math.max(0, Math.floor((x0 - ox) / b));
            int tz0 = (int) Math.max(0, Math.floor((z0 - oz) / b));
            int tx1 = (int) Math.min(N - 1, Math.floor((x1 - ox) / b));
            int tz1 = (int) Math.min(N - 1, Math.floor((z1 - oz) / b));
            if (tx1 < tx0 || tz1 < tz0) {
                return false;
            }
            int n = sum[(tz1 + 1) * (N + 1) + tx1 + 1] - sum[tz0 * (N + 1) + tx1 + 1] - sum[(tz1 + 1) * (N + 1) + tx0]
                    + sum[tz0 * (N + 1) + tx0];
            return n > 0;
        }
    }

    // -------------------------------------------------------------------------------------------- the storms ---

    /** What one frame's storm packing did: storms written, the drawn vertical extent (NaN when none), cells left out. */
    public record Storms(int written, double low, double high, int beyondRange, int overSlots) {}

    /** Hidden opacity steps (0 to 3) of a storm at {@code d} blocks: thirds from 24 km, none drawn from 26 km. */
    public static int stormHiddenSteps(double d) {
        if (!Double.isFinite(d)) {
            return SoftCloudRecords.FADE_STEPS;
        }
        return SoftCloudRecords.hiddenSteps(Math.max(0, Math.min(1, (STORM_RANGE - d) / (STORM_RANGE - STORM_FADE_START))));
    }

    /** A storm cell moved by its velocity (m/s, so {@code v / 20} blocks per tick) from the pack's tick to {@code tick}. */
    public static double[] advance(CloudCell c, double packTick, double tick) {
        double dt = Double.isFinite(tick - packTick) ? tick - packTick : 0;
        double vx = Double.isFinite(c.vx()) ? c.vx() / 20.0 : 0;
        double vz = Double.isFinite(c.vz()) ? c.vz() / 20.0 : 0;
        return new double[]{c.x() + vx * dt, c.z() + vz * dt};
    }

    private record Candidate(CloudCell cell, double x, double z, double distance, int hidden, boolean fringe) {}
    private static final Comparator<Candidate> NEAREST = Comparator.comparingDouble(Candidate::distance);
    private static final Comparator<Candidate> DIRECT_FIRST =
            Comparator.comparingInt((Candidate c) -> c.fringe() ? 1 : 0).thenComparing(NEAREST);

    // stormAnvil can still have density outside the nominal radius. Use the same oriented
    // box as stormGap in the march, padded for the coarsest voxel centre. Only test cells
    // rejected by the old disc, before building bubbles, assigning tiers or sampling ground.
    private static boolean anvilInRange(CloudCell c, double dx, double dz, double distance, double end) {
        double reach = c.anvilRadius();
        if (!(reach > 0 && c.r() > 0) || c.stage() == CloudGeometry.STAGE_TOWERING
                || c.stage() == CloudGeometry.STAGE_MERGED && c.a() < .2) return false;

        double voxel = StyleCTiers.width(StyleCTiers.TIERS - 1);
        double tower = .14 * c.r();
        // stormHeight's radial gate, at maximum stretch. Reject remote cells before pow.
        double maxTower = tower * Math.sqrt(FarStormScale.E_MAX);
        if (distance > end + Math.max(reach, 4 * maxTower) + 1.6 * maxTower + 2 * voxel) return false;

        double length = Math.hypot(c.anvilDirX(), c.anvilDirZ());
        boolean directed = length > 1e-12 && Double.isFinite(length);
        double ax = directed ? c.anvilDirX() / length : 1;
        double az = directed ? c.anvilDirZ() / length : 0;
        double along = dx * ax + dz * az;
        double across = Math.abs(dz * ax - dx * az);
        double radius = tower * FarStormScale.horizontalFactor(FarStormScale.factor(distance));
        double back = 1.6 * radius;
        double front = Math.max(reach, back);
        double du = Math.max(0, Math.max(along - 1.094 * front, -1.094 * back - along));
        double dw = Math.max(0, across - 1.094 * (1.5 * radius + .48 * front));
        double limit = end + .75 * voxel;
        return du * du + dw * dw <= limit * limit;
    }

    /**
     * Packs this frame's storms into the bubble and storm textures (cleared first), nearest first, prioritising
     * nominal intersections over conservative anvil fringes if the 16 slots would overflow. Each
     * cell is moved to {@code tick}, its {@link StormVolume} built at true scale, stretched by {@code E(d)} of its current
     * distance (design 1.5), placed in the camera frame ({@code offX}, {@code offZ}), seeded by its stable id, with its
     * {@link RainShaft} (radius widened by {@code sqrt E}, the ground from {@code groundAt}) and its stepped fade.
     *
     * @param groundAt the ground under a world XZ (NaN when unknown: the pack's ground is used)
     */
    public static Storms packStorms(List<CloudCell> cells, double packTick, double tick, double camX, double camZ,
                                    double offX, double offZ, double fallbackGround,
                                    java.util.function.DoubleBinaryOperator groundAt, float[] bubbles, float[] storms) {
        return packStorms(cells, packTick, tick, camX, fallbackGround + EYE, camZ, offX, offZ, fallbackGround, groundAt,
                bubbles, storms, null);
    }

    /**
     * {@link #packStorms(List, double, double, double, double, double, double, double, java.util.function.DoubleBinaryOperator,
     * float[], float[])} for a camera at height {@code camY}, each storm's tower and anvil given a voxel tier from
     * {@code tiers} (the backend's book, kept across frames on the render thread; a hand-over phase lasts
     * {@link StyleCTiers#STORM_STEP_TICKS}; null decides every storm afresh). CR18 fix round 2: a part's tier is its
     * <b>nearest</b> point's ({@link StyleCTiers#chooseNear}; the march samples the part at {@code max(tier, walk voxel)},
     * so its far side takes the walk's own voxel): the tower's (the bubbles and the flanking line within
     * {@code max(3.2 towerR hs, 4.1 towerR)}) and the anvil's own.
     */
    public static Storms packStorms(List<CloudCell> cells, double packTick, double tick, double camX, double camY,
                                    double camZ, double offX, double offZ, double fallbackGround,
                                    java.util.function.DoubleBinaryOperator groundAt, float[] bubbles, float[] storms,
                                    StyleCTiers tiers) {
        if (tiers != null) {
            tiers.begin();
        }
        java.util.Arrays.fill(bubbles, 0f);
        java.util.Arrays.fill(storms, 0f);
        int slot = 0;
        int beyond = 0;
        int over = 0;
        double lo = Double.POSITIVE_INFINITY;
        double hi = Double.NEGATIVE_INFINITY;
        List<Candidate> order = new ArrayList<>();
        for (CloudCell cell : cells) {
            double[] at = advance(cell, packTick, tick);
            double dx = camX - at[0], dz = camZ - at[1];
            double distance = Math.hypot(dx, dz);
            int hidden = stormHiddenSteps(distance);
            boolean fringe = CloudDistanceFade.cellBeyond(distance, Math.max(cell.r(), cell.anvilRadius()));
            if (hidden >= SoftCloudRecords.FADE_STEPS
                    || (fringe && !anvilInRange(cell, dx, dz, distance, CloudDistanceFade.fadeEnd()))) {
                beyond++;
                continue;
            }
            order.add(new Candidate(cell, at[0], at[1], distance, hidden, fringe));
        }
        // A conservative box must never displace a previously visible cell when the texture is full.
        order.sort(order.size() <= SoftFieldPack.BUBBLE_SLOTS ? NEAREST : DIRECT_FIRST);
        for (Candidate candidate : order) {
            CloudCell cell = candidate.cell();
            int hidden = candidate.hidden();
            if (slot >= SoftFieldPack.BUBBLE_SLOTS) {
                over++;
                continue;
            }
            CloudCell moved = new CloudCell(cell.id(), cell.kind(), cell.stage(), candidate.x(), candidate.z(),
                    cell.vx(), cell.vz(), cell.r(), cell.a(), cell.w(), cell.coreRate(), cell.flashPerMin(), cell.baseY(), cell.topY(), cell.elY(),
                    cell.anvilBaseY(), cell.anvilTopY(), cell.anvilRadius(), cell.anvilDirX(), cell.anvilDirZ());
            StormVolume s = StormVolume.of(moved);
            if (!(s.radius() > 0)) {
                continue;
            }
            double e = FarStormScale.factor(candidate.distance());
            double ml = Math.hypot(s.moveX(), s.moveZ());
            double mx = ml > 1e-12 ? s.moveX() / ml : 1;
            double mz = ml > 1e-12 ? s.moveZ() / ml : 0;
            double fx = s.centreX() - offX;
            double fz = s.centreZ() - offZ;
            // The equilibrium level is a ceiling. A young tower has not reached it yet.
            // Keep the detached upper ice when the lower updraft later collapses.
            boolean growing = s.stage() == CloudGeometry.STAGE_TOWERING
                    || s.stage() == CloudGeometry.STAGE_MERGED && cell.a() < .2;
            // A degenerate wire column can still carry rain. Give it a numerical floor, keep its shaft.
            double top = Math.max(s.baseY() + 1, growing ? s.topY() : s.elY());
            double anvilBase = Math.min(top, s.anvilBaseY());
            // Otherwise strong updrafts subtract almost the entire ice slab as a dome.
            double dome = Math.min(s.overshoot(), .45 * (top - anvilBase));
            SoftStormPack.Storm st = SoftStormPack.build(s.id(), fx, fz, s.radius(), s.baseY(), top, anvilBase,
                    Math.min(top, s.anvilTopY()), dome, growing ? 0 : s.anvilReach() / s.radius(),
                    s.anvilDirX(), s.anvilDirZ(), mx, mz, 0, e);
            SoftStormPack.pack(st, slot, bubbles, storms);
            SoftStormPack.shear(st, cell.kind(), s.updraft(), s.topY(), slot, bubbles);
            double g = groundAt == null ? Double.NaN : groundAt.applyAsDouble(s.centreX(), s.centreZ());
            RainShaft shaft = RainShaft.of(s, Double.isFinite(g) ? g : fallbackGround, 0);
            SoftStormPack.packShaft(storms, slot, shaft.centreX - offX, shaft.centreZ - offZ,
                    shaft.radius * FarStormScale.horizontalFactor(e), shaft.intensity, shaft.groundY, shaft.baseCoreY,
                    hidden, s.id());
            lo = Math.min(lo, Math.min(s.baseY(), shaft.groundY));
            hi = Math.max(hi, FarStormScale.stretchY(top, s.baseY(), e));
            double towerR = st.towerR;
            double towerReach = Math.max(3.2 * towerR * st.hs, 4.1 * towerR);
            double dTower = StyleCTiers.nearest(camX, camY, camZ, s.centreX(), s.centreZ(), towerReach, s.baseY(),
                    FarStormScale.stretchY(st.topY, s.baseY(), e));
            double anvilReach = Math.max(st.reach, 4 * towerR * st.hs) + 1.6 * towerR * st.hs;
            double dAnvil = StyleCTiers.nearest(camX, camY, camZ, s.centreX(), s.centreZ(), anvilReach,
                    FarStormScale.stretchY(st.anvilBase, s.baseY(), e), FarStormScale.stretchY(st.topY, s.baseY(), e));
            float towerCode = tiers == null ? settledNear(dTower) : tiers.updateNear(2 * s.id(), dTower, tick,
                    StyleCTiers.STORM_STEP_TICKS);
            float anvilCode = tiers == null ? settledNear(dAnvil) : tiers.updateNear(2 * s.id() + 1, dAnvil, tick,
                    StyleCTiers.STORM_STEP_TICKS);
            SoftStormPack.packTiers(storms, slot, towerCode, anvilCode);
            if (cell.kind() == CloudCell.KIND_SUPERCELL || cell.kind() == CloudCell.KIND_COMMANDED) {
                storms[SoftStormPack.channel(slot, SoftStormPack.T_TIER, 3)] = (float) (.75 * towerR);
            }
            slot++;
        }
        if (tiers != null) {
            tiers.end();
        }
        return new Storms(slot, lo <= hi ? lo : Double.NaN, lo <= hi ? hi : Double.NaN, beyond, over);
    }

    /** A settled storm part's code at nearest distance {@code d} (no history; CR18 fix round 2). */
    static float settledNear(double d) {
        int n = StyleCTiers.chooseNear(-1, d);
        return StyleCTiers.code(n, n, 0);
    }

    // --------------------------------------------------------------------------------------------- the frame ---

    /** The quality of one frame: the step cap and the effects (StyleCBudget decides them). */
    public record Quality(int stepCap, boolean rain, boolean airLight, int noiseMode) {}

    /**
     * The march's frame for the game: the key light, its colour and the haze from the shared frame values (the same
     * numbers the router writes to {@code CloudFrame}); the sky colours from the reference's sky model at the day time
     * and rain, its horizon replaced by the captured fog colour (so distant clouds haze toward vanilla's fog); the slab
     * from the pack and this frame's storms; the deck drift and the record grid's shift since the pack.
     */
    public static SoftMarchReference.Frame frame(CloudFrameValues v, double dayTime, double rain, Pack pack, Storms storms,
                                                 Quality quality, double densityScale, double deckShiftX, double deckShiftZ,
                                                 double lowDriftX, double lowDriftZ) {
        double day = finite(dayTime, 6000) % CloudPalette.DAY_TICKS;
        if (day < 0) {
            day += CloudPalette.DAY_TICKS;
        }
        SoftMarchReference.Frame fr = SoftMarchParityScene.frame((int) day, Math.max(0, Math.min(1, finite(rain, 0))));
        fr.lightX = v.lightX;
        fr.lightY = v.lightY;
        fr.lightZ = v.lightZ;
        fr.lightColour = new double[]{v.lightR, v.lightG, v.lightB};
        fr.lightIsSun = CloudPalette.sunElevationDeg(day) >= CloudFrameValues.MOON_BELOW_DEG;
        fr.skyHorizon = new double[]{SoftMarchReference.srgbToLinear(v.hazeR), SoftMarchReference.srgbToLinear(v.hazeG),
                SoftMarchReference.srgbToLinear(v.hazeB)};
        fr.hazeInvLength = v.inverseVisibility;
        fr.hazeHeight = v.hazeScaleHeight;
        fr.hazeCameraY = v.cameraY;
        fr.hazeGroundY = v.groundY;
        fr.whiteout = v.whiteout;
        fr.hazeQuantum = v.hazeStep;
        fr.bands = v.bands;
        fr.fadeEnd = v.fadeEnd;
        fr.stepCap = quality.stepCap();
        fr.noiseMode = quality.noiseMode();
        fr.game = true;
        fr.rain = quality.rain();
        fr.airLight = quality.airLight();
        fr.densityScale = densityScale;
        fr.driftX = deckShiftX;
        fr.driftZ = deckShiftZ;
        fr.deckSeedLow = DECK_SEED_LOW;
        fr.deckSeedMid = DECK_SEED_MID;
        fr.groundShade = pack == null ? 0 : pack.groundShade;
        fr.skipNearWidth = pack == null ? 0 : pack.nearSkipWidth;
        fr.recordShiftX = pack == null ? 0 : finite(lowDriftX, pack.driftX) - pack.driftX;
        fr.recordShiftZ = pack == null ? 0 : finite(lowDriftZ, pack.driftZ) - pack.driftZ;
        double lo = Double.POSITIVE_INFINITY;
        double hi = Double.NEGATIVE_INFINITY;
        if (pack != null && Double.isFinite(pack.fieldLow)) {
            lo = pack.fieldLow - SLAB_MARGIN_BELOW;
            hi = pack.fieldHigh + SLAB_MARGIN_ABOVE;
        }
        double rainLow = Double.POSITIVE_INFINITY;
        if (storms != null && Double.isFinite(storms.low())) {
            lo = Math.min(lo, storms.low() - SLAB_MARGIN_BELOW);
            hi = Math.max(hi, storms.high() + SLAB_MARGIN_ABOVE);
            rainLow = storms.low();
        }
        if (pack != null) {
            // The skip bands: where the cumulus and the decks can have density (a deck's ragged base and scud reach 40
            // below it, its rolling top 12 above); the march widens them for each voxel size.
            if (Double.isFinite(pack.cumulusLow)) {
                // The march widens the cumulus band by the walk's voxel and by the widest record tier it can meet there
                // (cumulusTierMap, set with the camera).
                fr.cumulusBandLow = pack.cumulusLow;
                fr.cumulusBandHigh = pack.cumulusHigh;
            }
            if (Double.isFinite(pack.deckLow)) {
                fr.deckBandLow = pack.deckLow - 40;
                fr.deckBandHigh = pack.deckHigh + 12;
            }
        }
        if (lo <= hi) {
            fr.fieldYMin = Math.max(CloudGeometry.MIN_Y - SLAB_MARGIN_BELOW, lo);
            fr.fieldYMax = hi;
            fr.slabLowest = Math.min(fr.fieldYMin, quality.rain() && Double.isFinite(rainLow) ? rainLow : fr.fieldYMin);
        } else {
            // Nothing to draw: an empty slab, so no ray is marched.
            fr.fieldYMin = 0;
            fr.fieldYMax = -1;
            fr.slabLowest = 0;
        }
        return fr;
    }

    /**
     * CR18 fix round 1: the frame's cumulus tier map ({@link SoftMarchReference.Frame#cumulusTierMap}; also sets the
     * distances from which it applies, {@link SoftMarchReference.Frame#cumulusTierFromLow}) for a camera: for
     * each walk voxel width, the widest tier of any record whose sampled region (its bound grown by 1.75 of its tier's
     * width and a walk voxel's 0.75 of 128, its heights by a quarter of the width below and 1.25 of it above) lies at a ray
     * distance that walk width serves ({@code (75 v, 150 v]}, from 0 for 4 blocks, to the end for 128). Records move with
     * the frame's record shift.
     */
    public static int cumulusTierMap(Pack pack, SoftMarchReference.Frame fr, double camX, double camY, double camZ) {
        fr.cumulusTierFromLow = 0xFFFFFF;
        fr.cumulusTierFromHigh = 0xFFFFFF;
        if (pack == null || !Double.isFinite(pack.cumulusLow)) {
            return 0;
        }
        double[] from = new double[StyleCTiers.TIERS];
        java.util.Arrays.fill(from, Double.POSITIVE_INFINITY);
        SoftCloudRecords.Grid g = pack.records;
        double gox = g.originX + fr.recordShiftX;
        double goz = g.originZ + fr.recordShiftZ;
        int[] widest = new int[StyleCTiers.TIERS];
        float[] d = g.data;
        for (int iz = 0; iz < g.side; iz++) {
            for (int ix = 0; ix < g.side; ix++) {
                int at = ((iz * g.side + ix) * SoftCloudRecords.TEXELS) * 4;
                if (!(d[at + 2] > 0)) {
                    continue;
                }
                double w = SoftCloudRecords.tierWidth(g, ix, iz);
                if (!(w > 4)) {
                    continue;
                }
                double cx = gox + d[at];
                double cz = goz + d[at + 1];
                double grow = 1.75 * w + 1 + 96;
                double r = d[at + 6] + grow;
                double y0 = d[at + 4] - 0.25 * w - 1 - 96;
                double y1 = d[at + 4] + d[at + 3] + 1.25 * w + 1 + 96;
                double h = Math.hypot(cx - camX, cz - camZ);
                double dh = Math.max(0, h - r);
                double dv = camY < y0 ? y0 - camY : (camY > y1 ? camY - y1 : 0);
                double near = Math.hypot(dh, dv);
                double far = StyleCTiers.farthest(camX, camY, camZ, cx, cz, r, y0, y1);
                int idx = (int) Math.round(Math.log(w / 4) / Math.log(2));
                for (int n = 0; n < StyleCTiers.TIERS; n++) {
                    double lo = n == 0 ? 0 : StyleCTiers.FIRST_SHELL * (1 << (n - 1));
                    double hi = n == StyleCTiers.TIERS - 1 ? Double.POSITIVE_INFINITY : StyleCTiers.FIRST_SHELL * (1 << n);
                    if (near <= hi && far >= lo) {
                        widest[n] = Math.max(widest[n], idx);
                        if (w > StyleCTiers.width(n)) {
                            from[n] = Math.min(from[n], near);
                        }
                    }
                }
            }
        }
        int map = 0;
        int low = 0;
        int high = 0;
        for (int n = 0; n < StyleCTiers.TIERS; n++) {
            map |= Math.max(0, Math.min(5, widest[n])) << (3 * n);
            // In units of the walk voxel, rounded down (so the band widens no later than it must); 255 is none.
            int units = Double.isFinite(from[n]) ? (int) Math.max(0, Math.min(254, Math.floor(from[n] / StyleCTiers.width(n))))
                    : 255;
            if (n < 3) {
                low |= units << (8 * n);
            } else {
                high |= units << (8 * (n - 3));
            }
        }
        fr.cumulusTierFromLow = low;
        fr.cumulusTierFromHigh = high;
        return map;
    }

    /** The mirror's camera for a world camera and a clip-to-camera-relative matrix (column-major, 16 values). */
    public static SoftMarchReference.Camera camera(double x, double y, double z, double[] invViewProj, Pack pack,
                                                   SoftMarchReference.Frame fr) {
        SoftMarchReference.Camera c = new SoftMarchReference.Camera();
        c.x = x;
        c.y = y;
        c.z = z;
        System.arraycopy(invViewProj, 0, c.invViewProj, 0, 16);
        c.originX = pack == null ? x - SoftMarchScene.WINDOW_HALF_BLOCKS : pack.layerOriginX + fr.recordShiftX;
        c.originZ = pack == null ? z - SoftMarchScene.WINDOW_HALF_BLOCKS : pack.layerOriginZ + fr.recordShiftZ;
        c.blocksPerTexel = SoftFieldPack.BLOCKS_PER_TEXEL;
        return c;
    }

    /**
     * The {@code CloudMarch} block for a frame: the matrix, the camera in the camera frame with the step cap, the layer
     * window in the camera frame, the deck noise shift (already relative to the camera frame), the game mode and the
     * density scale.
     */
    public static CloudMarchUniform.Values marchValues(float[] invViewProj, double camX, double camY, double camZ,
                                                       Pack pack, SoftMarchReference.Frame fr) {
        CloudMarchUniform.Values v = new CloudMarchUniform.Values();
        System.arraycopy(invViewProj, 0, v.invViewProj, 0, 16);
        double offX = frameOffset(camX);
        double offZ = frameOffset(camZ);
        v.cameraX = (float) (camX - offX);
        v.cameraY = (float) camY;
        v.cameraZ = (float) (camZ - offZ);
        v.stepCap = fr.stepCap;
        double lox = pack == null ? layerOrigin(camX, 0) : pack.layerOriginX + fr.recordShiftX;
        double loz = pack == null ? layerOrigin(camZ, 0) : pack.layerOriginZ + fr.recordShiftZ;
        v.originX = (float) (lox - offX);
        v.originZ = (float) (loz - offZ);
        v.blocksPerTexel = (float) SoftFieldPack.BLOCKS_PER_TEXEL;
        v.texelsAcross = SoftFieldPack.HALF_TEXELS;
        v.driftX = (float) fr.driftX;
        v.driftZ = (float) fr.driftZ;
        v.mode = 1;
        v.densityScale = (float) fr.densityScale;
        return v;
    }

    private static double finite(double v, double fallback) {
        if (Double.isFinite(v)) {
            return v;
        }
        CLAMPED.incrementAndGet();
        return fallback;
    }

    /** Inputs replaced since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }
}
