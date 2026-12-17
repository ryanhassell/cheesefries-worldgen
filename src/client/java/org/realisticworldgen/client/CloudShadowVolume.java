package org.realisticworldgen.client;

import org.realisticworldgen.client.clouds.ShadowMask;

/** The cloud questions the sky effects ask: a ground shadow's opacity and the first cloud along a sight line. Both are
 *  answered only by the shared {@link ShadowMask} ({@link #maskOpacity}, {@link #maskFirst}); the Wave-1 prism path was
 *  retired with {@code VolumetricCloudRenderer} (CR25). */
final class CloudShadowVolume {
    /** The largest ground-shadow opacity, the same cap as {@link CloudShadowProjection#opacity}. */
    static final double MASK_CAP = .82;

    record Hit(double x, double y, double z) {}

    /** A ground-shadow opacity for a receiver, from the shared mask. */
    interface Opacity {
        double opacity(double x, double y, double z, double rain);
    }

    /** A first-cloud query along a sight line, from the shared mask. */
    interface Hits {
        Hit first(double x, double y, double z, double dirX, double dirY, double dirZ, boolean fairOnly);
    }

    private CloudShadowVolume() {}

    /**
     * The ground-shadow opacity of a receiver from the shared mask (CR8): the mask's sun-ray shading, reduced by local
     * rain with the same share as the projection path, and capped at {@link #MASK_CAP}.
     */
    static double maskOpacity(ShadowMask mask, double x, double y, double z, double sunX, double sunY, double sunZ,
                              double rain) {
        double shade = mask.shade(x, y, z, sunX, sunY, sunZ);
        return Math.clamp(shade * DistantStormCloudShadow.localShare(rain), 0, MASK_CAP);
    }

    /** The first cloud on a sight line from the shared mask (CR8), in this class's {@link Hit} type. */
    static Hit maskFirst(ShadowMask mask, double x, double y, double z, double dirX, double dirY, double dirZ,
                         boolean fairOnly) {
        ShadowMask.Hit hit = mask.first(x, y, z, dirX, dirY, dirZ, fairOnly);
        return hit == null ? null : new Hit(hit.x(), hit.y(), hit.z());
    }
}
