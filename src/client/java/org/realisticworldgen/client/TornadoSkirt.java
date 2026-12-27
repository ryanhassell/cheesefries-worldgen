package org.realisticworldgen.client;

import org.realisticworldgen.client.clouds.FunnelGeometry;

/** Ground contact and short, inward-moving outer skirt on the existing look E particle pool. */
final class TornadoSkirt {
    private TornadoSkirt() {}

    // Existing sprite, upward speed, lift limit and full width, in blocks and seconds.
    enum Surface {
        SAND(6, 2.3, 4, 1.4), SOIL(2, 1.7, 3, .30), GRASS(4, 2.8, 5, .32),
        TREE(3, 3.2, 6, .32), MUD(2, .85, 1.4, .28), GRAVEL(2, 1.05, 1.7, .22),
        SNOW(6, 2.1, 3.5, 1.1), WATER(1, 1.5, 2.4, .85), HARD(-1, 0, 0, 0);

        final int sprite;
        final double speed, lift, size;

        Surface(int sprite, double speed, double lift, double size) {
            this.sprite = sprite;
            this.speed = speed;
            this.lift = lift;
            this.size = size;
        }

        // Hard ground, spray, powder and heavy wet material never supply the high dirt column.
        boolean bulk() {
            return this == SAND || this == SOIL || this == GRASS || this == TREE;
        }

        int piece(int kind) {
            if (kind < 3 || kind > 5) return kind;
            return switch (this) {
                case TREE -> kind == 4 ? 3 : kind;
                case GRASS -> 4;
                case SAND -> 0;
                default -> 2;
            };
        }
    }

    // Like the funnel mesh, the raw frame pair needs the view's health fade exactly once.
    static double pickupAlpha(VortexFeed.Item it, double health) {
        double alpha = it.alpha * health;
        return it.touchdown && it.reach >= 1 && it.groundSrc == 0 && Double.isFinite(it.groundY)
                && alpha >= .3 && it.windFactor() >= .25 && it.rc > 0 ? Math.min(1, alpha) : 0;
    }

    static int slots(int free, boolean reduced) {
        return Math.clamp(free, 0, reduced ? 1 : 2);
    }

    static boolean lifts(Surface surface, int kind) {
        return surface != Surface.HARD && (kind != FunnelGeometry.KIND_WATERSPOUT || surface == Surface.WATER);
    }

    static double radius(double core, double visible, double wind, double sample) {
        // Just beyond the visible skirt. During rope-out the foot shrinks with wind.
        return Math.max(1, (1.14 + .35 * sample) * Math.min(core, 1.2 * visible) * wind);
    }
}
