package org.realisticworldgen.client;

import net.minecraft.util.ARGB;
import org.realisticworldgen.atlas.MapRaster;

/** Canvas policy. Camera motion is independent of raster cadence and atlas page arrival. */
final class MapFramePolicy {
    private MapFramePolicy() {}

    static final long SETTLE_NS = 300_000_000L;

    static int resolution(int physical) {
        return physical >= 512 ? MapRaster.MAX_TEXTURE : physical >= 256 ? 512 : 256;
    }

    static long interval(MapRaster.Camera cam) {
        return cam.regional() ? 66_666_667L : 50_000_000L;
    }

    // Compare the immutable atlas by identity. Never walk thousands of samples on the GUI thread.
    record Source(Object atlas, MapRaster.Camera camera, int revision) {
        boolean matches(Source other) {
            return other != null && atlas == other.atlas && revision == other.revision && camera.equals(other.camera);
        }

        boolean usable(Source wanted, Source uploaded, boolean moving) {
            if (atlas != wanted.atlas || revision != wanted.revision || matches(uploaded)) return false;
            var goal = wanted.camera;
            if (camera.equals(goal)) return true;
            if (!moving || !compatible(camera, goal)) return false;
            // A slow worker must still make progress during a continuous drag, never step backwards.
            return uploaded == null || !compatible(uploaded.camera, goal)
                    || distance(camera, goal) < distance(uploaded.camera, goal);
        }
    }

    private static boolean compatible(MapRaster.Camera a, MapRaster.Camera b) {
        return a.regional() == b.regional() && a.surface() == b.surface() && a.sea() == b.sea()
                && a.layer() == b.layer() && a.level() == b.level() && a.style().equals(b.style());
    }

    private static double distance(MapRaster.Camera a, MapRaster.Camera b) {
        if (a.regional()) return Math.hypot(a.centerX()-b.centerX(), a.centerZ()-b.centerZ()) / b.span()
                + Math.abs(Math.log(a.span()/b.span()));
        return Math.abs(Math.IEEEremainder(a.yaw()-b.yaw(), 2*Math.PI))
                + Math.abs(Math.IEEEremainder(a.pitch()-b.pitch(), 2*Math.PI)) + Math.abs(a.zoom()-b.zoom());
    }

    /** Fractional GUI transform of the committed square. Flat projection is affine. Never warp a globe
     *  or reproject across a distant jump or wrap seam. The caller holds its last valid display there. */
    record Preview(double x, double y, double scale) {}
    static Preview preview(MapRaster.Camera bitmap, MapRaster.Camera goal) {
        if (!bitmap.regional() || !compatible(bitmap, goal)) return null;
        double scale = bitmap.span()/goal.span();
        double dx = (bitmap.centerX()-goal.centerX())/goal.span();
        double dz = (bitmap.centerZ()-goal.centerZ())/goal.span();
        if (scale < .8 || scale > 1.5 || Math.abs(dx) > .20 || Math.abs(dz) > .20) return null;
        return new Preview((1-scale)*.5+dx, (1-scale)*.5+dz, scale);
    }

    /** Same conversion as NativeImage.setPixel. The raster owns its output until completion. */
    static int[] nativePixels(int[] pixels) {
        for (int i=0; i<pixels.length; i++) pixels[i]=ARGB.toABGR(pixels[i]);
        return pixels;
    }
}
