package org.realisticworldgen.client.clouds.gpu;

import org.realisticworldgen.client.clouds.style.c.SoftCloudRecords;
import org.realisticworldgen.client.clouds.style.c.SoftFieldPack;
import org.realisticworldgen.client.clouds.style.c.SoftMarchParityScene;
import org.realisticworldgen.client.clouds.style.c.SoftMarchReference;
import org.realisticworldgen.client.clouds.style.c.SoftStormPack;

/**
 * CR18: what the spike probe ({@link CloudProbe}, CLOUD-RENDERER.md 2.7) hands the style C march, pure, so a test can
 * render it through the mirror ({@link SoftMarchReference}) exactly as the probe fills the shader. The probe's sphere is
 * one cumulus record ({@link SoftCloudRecords#writeGrown}) of the sphere's radius whose main body is centred on the
 * sphere, in a one-cell record grid around it; the march runs in <b>reference mode</b> ({@code DriftAndTier} = (0, 0, 0,
 * 1)) with a noon sky, a slab spanning the cloud, and the layer window moved a million blocks away (the probe's own
 * layer map is cumulus-typed, which the march never draws, so no layer texel is read). The uniforms go through
 * {@link CloudMarchUniform#write} and {@link CloudMarchFieldUniform#fill} with the real camera and the 65,536-block frame
 * offset, so {@code AnchorPos + CameraLocal} is {@code CameraPos} in one frame.
 */
public final class CloudProbeMarch {
    /** The probe's march step cap. */
    public static final int STEP_CAP = 256;
    /** The sphere cloud's seed (any constant). */
    public static final long SPHERE_SEED = 0x5FE4E0L;
    /** The record grid's one cell: wide enough that the 3 by 3 lookup around any point of the cloud finds it. */
    public static final double CELL = 256;
    /** The sphere cloud's height: twice its radius. */
    public static final double HEIGHT_FACTOR = 2;
    /** Where the layer window goes: far from any point a ray of the probe can reach. */
    public static final double WINDOW_AWAY = 1_000_000;
    /** The noon sky of the probe's frame. */
    public static final int DAY_TICK = 6000;

    private CloudProbeMarch() {}

    /** The one-cell record grid holding the sphere cloud, centred on the sphere. */
    public static SoftCloudRecords.Grid records(CloudProbeScene scene) {
        SoftCloudRecords.Grid g = SoftCloudRecords.newGrid(scene.sphereX() - CELL / 2, scene.sphereZ() - CELL / 2, CELL, 1);
        double r = CloudProbeScene.SPHERE_RADIUS;
        double h = HEIGHT_FACTOR * r;
        // The main puff's centre is base + 0.80 h * 0.30 (SoftCloudRecords: top 0.80 h, lift 0.30): put it on the sphere.
        double base = scene.sphereY() - 0.80 * h * SoftCloudRecords.LIFT_BODY;
        SoftCloudRecords.writeGrown(g, 0, 0, scene.sphereX(), scene.sphereZ(), r, 1, h, base, SoftCloudRecords.NO_LAYER_TOP,
                SPHERE_SEED, 0);
        return g;
    }

    /** The mirror's frame of the probe: reference mode, the noon sky, the slab around the cloud. */
    public static SoftMarchReference.Frame frame(CloudProbeScene scene) {
        SoftMarchReference.Frame fr = SoftMarchParityScene.frame(DAY_TICK, 0);
        double r = CloudProbeScene.SPHERE_RADIUS;
        double base = scene.sphereY() - 0.80 * HEIGHT_FACTOR * r * SoftCloudRecords.LIFT_BODY;
        fr.slabLowest = base - 8;
        fr.fieldYMin = base - 8;
        fr.fieldYMax = base + HEIGHT_FACTOR * r + 8;
        fr.stepCap = STEP_CAP;
        fr.game = false;
        fr.densityScale = 1;
        return fr;
    }

    /** The mirror's camera at a world camera with a clip-to-camera-relative matrix (column-major, 16 values). */
    public static SoftMarchReference.Camera camera(double x, double y, double z, double[] invViewProj) {
        SoftMarchReference.Camera c = new SoftMarchReference.Camera();
        c.x = x;
        c.y = y;
        c.z = z;
        System.arraycopy(invViewProj, 0, c.invViewProj, 0, 16);
        c.originX = x + WINDOW_AWAY;
        c.originZ = z + WINDOW_AWAY;
        c.blocksPerTexel = SoftFieldPack.BLOCKS_PER_TEXEL;
        return c;
    }

    /** The mirror's fields of the probe: no layer, the sphere record, no storm. */
    public static SoftMarchReference.Fields fields(CloudProbeScene scene) {
        return new SoftMarchReference.Fields(SoftFieldPack.newLayerMap(), records(scene), SoftFieldPack.newBubbleTexture(),
                SoftStormPack.newStormTexture(), null);
    }

    /** The camera frame's offset along one axis (the 65,536-block {@link CloudMarchUniform#PRECISION} frame). */
    public static double frameOffset(double world) {
        return Double.isFinite(world) ? Math.floor(world / CloudMarchUniform.PRECISION) * CloudMarchUniform.PRECISION : 0;
    }

    /** The {@code CloudMarch} block: the camera and the layer window in the camera frame, reference mode, density 1. */
    public static CloudMarchUniform.Values marchValues(float[] invViewProj, SoftMarchReference.Camera cam) {
        CloudMarchUniform.Values v = new CloudMarchUniform.Values();
        System.arraycopy(invViewProj, 0, v.invViewProj, 0, 16);
        double offX = frameOffset(cam.x);
        double offZ = frameOffset(cam.z);
        v.cameraX = (float) (cam.x - offX);
        v.cameraY = (float) cam.y;
        v.cameraZ = (float) (cam.z - offZ);
        v.stepCap = STEP_CAP;
        v.originX = (float) (cam.originX - offX);
        v.originZ = (float) (cam.originZ - offZ);
        v.blocksPerTexel = (float) cam.blocksPerTexel;
        v.texelsAcross = SoftFieldPack.HALF_TEXELS;
        v.driftX = 0;
        v.driftZ = 0;
        v.mode = 0;
        v.densityScale = 1;
        return v;
    }

    /** The {@code CloudMarchField} block: the record grid, slab, sky and anchor in the same camera frame. */
    public static CloudMarchFieldUniform.Values fieldValues(SoftMarchReference.Frame fr, SoftCloudRecords.Grid grid,
                                                            SoftMarchReference.Camera cam) {
        CloudMarchFieldUniform.Values v = new CloudMarchFieldUniform.Values();
        CloudMarchFieldUniform.fill(v, fr, grid, cam, frameOffset(cam.x), frameOffset(cam.z));
        return v;
    }
}
