package org.realisticworldgen.client.clouds.gpu;

import org.realisticworldgen.client.clouds.style.c.SoftCloudRecords;
import org.realisticworldgen.client.clouds.style.c.SoftFieldPack;
import org.realisticworldgen.client.clouds.style.c.SoftMarchReference;
import org.realisticworldgen.client.clouds.style.c.SoftMarchScene;
import org.realisticworldgen.client.clouds.style.c.SoftNoise64;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * CR17: the std140 layout of the {@code CloudMarchField} uniform block of style C's march ({@code rwg_cloud_march.fsh}):
 * the values the reference port needs beyond CR16's {@code CloudMarch} block. Twelve vec4, 192 bytes (CR18 added {@code Bands}
 * and {@code Tiers}).
 *
 * <pre>
 * offset  member        contents
 *   0     RecordGrid    xy world XZ of record cell (0, 0), in CameraPos's frame; z cell size (blocks); w cells per side
 *  16     Slab          x lowest Y a ray marches from; y field yMin; z field yMax; w ground shade 0..1
 *  32     SkyZenith     rgb zenith sky colour (linear); a 1 when the key light is the sun, 0 for the moon
 *  48     SkyHorizon    rgb horizon sky colour (linear); a sunrise and sunset glow weight
 *  64     GlowColour    rgb glow colour (linear); a noise mode for the reference build only (0 value noise, 1 atlas)
 *  80     DeckSeedLow   the low deck slab's 64-bit seed as four 16-bit chunks, low first
 *  96     DeckSeedMid   the mid deck slab's seed, the same way
 * 112     AnchorPos     xyz the voxel walk's anchor in CameraPos's frame: multiples of 128 (X, Z) and 64 (Y); w (CR18)
 *                       the widest voxel for which a near-flagged empty record cell may be skipped (0 never)
 * 128     CameraLocal   xyz the camera relative to the anchor, computed in double precision (exact), so the shader's
 *                       float voxel walk never indexes voxels from raw world coordinates; w (CR18) the game
 *                       mode effects, bit 1 rain shafts, bit 2 air light
 * 144     Bands         (CR18, game mode) x, y the cumulus' lowest base and highest top; z, w the decks' lowest and
 *                       highest density (base - 40, top + 12). Outside the storm envelope no density lies outside them
 *                       (widened per voxel by the march), so it jumps across the gaps; a band with x &gt; y is empty
 * 160     Tiers         (CR18 fix round 1, game mode) x the cumulus tier map (for each walk voxel width, 3 bits, the widest
 *                       record tier it can meet); y, z the ray distances (in walk voxels, 8 bits each) from which it can;
 *                       w live storm rows plus one, or 0 to scan every slot (reference frames).
 *                       Integers below 2^24, exact in a float (SoftMarchReference.Frame#cumulusTierMap)
 * 176     DeckPull      xy current-to-previous texel offset, z current weight, w current atlas page plus one (0 for probes)
 * </pre>
 *
 * <h2>Record grid alignment (CR18 must keep it)</h2>
 * The record grid's origin ({@code RecordGrid.xy}) is aligned to <b>cloud space</b>, not to the world window: it is
 * {@code drift + CELL * floor((windowOrigin - drift) / CELL)} on each axis ({@link SoftMarchScene#recordOrigin}), so every
 * cloud-space cell of {@code CumulusField} falls in exactly one record cell. A grid anchored in the world would let two
 * drifting clouds share a record cell, the packer would drop the smaller one, and which pairs collide would change with
 * every drift step and camera move (clouds blinking out and in). The shader reads the same uniform for its record lookup
 * and for the record centres, so the packer and the lookup cannot disagree. Any later change to how the window, the drift
 * or the packing moves (CR18's backend) must keep this alignment.
 *
 * <p>{@link #fill} maps the mirror's {@link SoftMarchReference.Frame} and a {@link SoftCloudRecords.Grid} onto the
 * block, so the shader and the mirror read the same numbers. This class touches no GPU object; every value is clamped or
 * replaced and counted ({@link #clampedInputs()}), never thrown on.
 */
public final class CloudMarchFieldUniform {
    public static final int OFFSET_RECORD_GRID = 0;
    public static final int OFFSET_SLAB = 16;
    public static final int OFFSET_SKY_ZENITH = 32;
    public static final int OFFSET_SKY_HORIZON = 48;
    public static final int OFFSET_GLOW_COLOUR = 64;
    public static final int OFFSET_DECK_SEED_LOW = 80;
    public static final int OFFSET_DECK_SEED_MID = 96;
    public static final int OFFSET_ANCHOR_POS = 112;
    public static final int OFFSET_CAMERA_LOCAL = 128;
    public static final int OFFSET_BANDS = 144;
    public static final int OFFSET_TIERS = 160;
    public static final int OFFSET_DECK_PULL = 176;
    /** The block's size in bytes: twelve vec4. */
    public static final int SIZE = 192;
    /** Member names as the shader declares them, in order. */
    public static final String[] MEMBERS = {"RecordGrid", "Slab", "SkyZenith", "SkyHorizon", "GlowColour", "DeckSeedLow",
            "DeckSeedMid", "AnchorPos", "CameraLocal", "Bands", "Tiers", "DeckPull"};
    /** The uniform block's name in the shader and in the bind group layout. */
    public static final String BLOCK = "CloudMarchField";

    private static final AtomicLong CLAMPED = new AtomicLong();

    private CloudMarchFieldUniform() {}

    /** The 48 floats of one block, in order. A new block is the empty field (no slab: nothing is marched). */
    public static final class Values {
        public final float[] v = new float[SIZE / 4];
    }

    /**
     * Fills {@code out} from a mirror frame, the record grid it reads and the camera. {@code offsetX} and
     * {@code offsetZ} are the world offset the camera's {@code CameraPos} is taken relative to (0 when the camera is in
     * world blocks, a multiple of 65,536 otherwise), so the grid origin and the anchor land in the same frame. The anchor
     * is {@link SoftMarchReference#anchorOf} of the world camera, computed in doubles; {@code CameraLocal} is the world
     * camera minus the anchor, also in doubles.
     */
    public static void fill(Values out, SoftMarchReference.Frame fr, SoftCloudRecords.Grid grid,
                            SoftMarchReference.Camera cam, double offsetX, double offsetZ) {
        float[] v = out.v;
        // CR18: the grid moves with its drift between packs (0 for the reference parity frames).
        v[0] = (float) (grid.originX + fr.recordShiftX - offsetX);
        v[1] = (float) (grid.originZ + fr.recordShiftZ - offsetZ);
        v[2] = (float) grid.cell;
        v[3] = grid.side;
        v[4] = (float) fr.slabLowest;
        v[5] = (float) fr.fieldYMin;
        v[6] = (float) fr.fieldYMax;
        v[7] = (float) Math.max(0, Math.min(1, fr.groundShade));
        for (int i = 0; i < 3; i++) {
            v[8 + i] = (float) fr.skyZenith[i];
            v[12 + i] = (float) fr.skyHorizon[i];
            v[16 + i] = (float) fr.glowColour[i];
        }
        v[11] = fr.lightIsSun ? 1f : 0f;
        v[15] = (float) Math.max(0, Math.min(1, fr.glowAlpha));
        v[19] = fr.noiseMode == SoftMarchReference.NOISE_ATLAS ? 1f : 0f;
        System.arraycopy(SoftNoise64.chunks16(fr.deckSeedLow), 0, v, 20, 4);
        System.arraycopy(SoftNoise64.chunks16(fr.deckSeedMid), 0, v, 24, 4);
        double[] anchor = SoftMarchReference.anchorOf(cam.x, cam.y, cam.z);
        v[28] = (float) (anchor[0] - offsetX);
        v[29] = (float) anchor[1];
        v[30] = (float) (anchor[2] - offsetZ);
        v[31] = (float) fr.skipNearWidth;
        v[32] = (float) (cam.x - anchor[0]);
        v[33] = (float) (cam.y - anchor[1]);
        v[34] = (float) (cam.z - anchor[2]);
        v[35] = effects(fr);
        v[36] = (float) fr.cumulusBandLow;
        v[37] = (float) fr.cumulusBandHigh;
        v[38] = (float) fr.deckBandLow;
        v[39] = (float) fr.deckBandHigh;
        v[40] = fr.cumulusTierMap;
        v[41] = fr.cumulusTierFromLow;
        v[42] = fr.cumulusTierFromHigh;
        v[43] = 0;
        v[44] = (float) fr.previousTexelX;
        v[45] = (float) fr.previousTexelZ;
        v[46] = (float) fr.deckWeight;
        v[47] = fr.deckPage + 1;
    }

    /** After {@link #fill}, limit the game march to the packed prefix. Zero live rows encode as 1. */
    public static void setStormRows(Values out, int written) {
        int rows = Math.max(0, Math.min(SoftFieldPack.BUBBLE_SLOTS, written));
        if (rows != written) {
            CLAMPED.incrementAndGet();
        }
        out.v[43] = rows + 1;
    }

    /** {@code CameraLocal.w}: the game mode's effect bits (1 rain shafts, 2 air light); 0 outside the game mode. */
    public static float effects(SoftMarchReference.Frame fr) {
        if (!fr.game) {
            return 0;
        }
        return (fr.rain ? 1 : 0) + (fr.airLight ? 2 : 0);
    }

    /** Writes the block at the buffer's position in std140 order; non-finite values become 0 and are counted. */
    public static void write(ByteBuffer out, Values values) {
        for (float f : values.v) {
            if (Float.isFinite(f)) {
                out.putFloat(f);
            } else {
                CLAMPED.incrementAndGet();
                out.putFloat(0f);
            }
        }
    }

    /** Number of inputs that were replaced since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }
}
