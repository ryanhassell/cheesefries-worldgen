package org.realisticworldgen.client.clouds;

import java.util.List;

/**
 * Where the funnel ends under the cloud deck (TL-r3). The funnel is drawn from the ground to the cell base the simulation holds, but the
 * deck the map draws near a tornado is the GRID deck ({@code CloudGeometry.layers}), whose base the rain lowers (lclEff) and whose lumps
 * hang up to {@link DeckField#MAX_DEPTH} blocks under it. That deck lies between the camera and the funnel, so a funnel taller than the
 * deck is hidden behind it: the funnel's top is the lowest map deck base at the axis, a little inside the deck, and never above the cell base.
 *
 * <p>Pure: no Minecraft types. A NaN deck means no deck there; the funnel keeps the cell base.
 */
public final class FunnelDeck {
    /** A deck with less cover than this is not a roof the funnel hides under (the map's own cover floor is lower; this keeps holes honest). */
    public static final double MIN_COVER = 0.35;
    /** How far under the deck's flat base the funnel's top sits, blocks: inside the hanging lumps (they average 8 and reach {@link DeckField#MAX_DEPTH}). */
    public static final double INTO_DECK = 2.0;

    private FunnelDeck() {}

    /** Never fade an approach inside look E's full-body range, even with a tiny cloud slider. */
    public static final double KEEP_DISTANCE = 3_000;

    /** A distant tornado has no parent id on the wire. Only taper a convincing supercell
     * match. No cell data, ambiguous neighbours and independent spouts retain their warning. */
    public static double distantCoverage(FunnelGeometry.Params p, double distance, double end, List<CloudCell> cells) {
        if (!(end > 0 && distance > KEEP_DISTANCE) || p.kind != FunnelGeometry.KIND_TORNADO) return 1;
        CloudCell parent = null;
        double best = 0, second = 0;
        for (int i = 0; i < cells.size(); i++) {
            CloudCell c = cells.get(i);
            if (c.kind() != CloudCell.KIND_SUPERCELL || !(c.topY() > c.baseY() && c.r() > 0)) continue;
            // Normal touchdown lies 0.39 radii off centre. A growing or dying
            // neighbour must not switch the whole funnel on as its rim passes.
            double offset = Math.hypot(c.x() - p.cx, c.z() - p.cz) / c.r();
            if (!(offset < 1)) continue;
            double t = Math.min(1, 2 * (1 - offset));
            double velocity = Math.hypot(c.vx() - p.vx, c.vz() - p.vz);
            double score = t * t * (3 - 2 * t) * CloudDistanceFade.opacity(velocity, 1);
            if (score > best) {
                second = best;
                best = score;
                parent = c;
            } else if (score > second) second = score;
        }
        if (parent == null || best == second) return 1;
        // Equal candidates are ambiguous. Fade the suppression to zero before a swap.
        double match = best - second;
        double edge = nearest(parent, p.camX, p.camZ);
        if (!Double.isFinite(edge + match)) return 1;
        // Ease over 3/8 of the maximum cloud range after the 3 km tier
        // change. A low slider must not cut from full to zero on that step.
        double t = Math.min(1, (distance - KEEP_DISTANCE) / 768);
        return 1 - match * (t * t * (3 - 2 * t)) * (1 - CloudDistanceFade.opacity(edge, end));
    }

    // Horizontal distance to the union used by CloudWorker.outsideFade, including
    // the widened, downshear anvil. The axis may be outside while the parent is in view.
    static double nearest(CloudCell c, double x, double z) {
        double dx = c.x() - x, dz = c.z() - z, d = Math.hypot(dx, dz);
        double reach = c.anvilRadius();
        double edge = d - Math.max(c.r(), reach);
        if (!(reach > 0)) return edge;
        double width = FarStormScale.horizontalFactor(FarStormScale.factor(d));
        double shift = .5 * (StormVolume.ANVIL_DOWNSHEAR - StormVolume.ANVIL_UPWIND) * reach * width;
        double radius = (.60 * reach + Math.max(136, .08 * c.r() + 16)) * width;
        double ax = c.anvilDirX(), az = c.anvilDirZ(), length = Math.hypot(ax, az);
        if (!(length > 1e-12) || !Double.isFinite(length)) {
            ax = 1;
            az = 0;
            length = 1;
        }
        return Math.min(edge, Math.hypot(dx + ax * (shift / length), dz + az * (shift / length)) - radius);
    }

    /** Embed the broad rim a little way in the actual deck, even over a distant, projected foot. */
    static double joinY(FunnelGeometry.Params p) {
        double height = p.baseY - FunnelGeometryE.shapeGround(p);
        return p.baseY + Math.clamp(0.04 * height, INTO_DECK + 1, 7);
    }

    /** Light scattered by the deck fills the shadows at the join, falling away toward the hanging folds. */
    static double ambientFill(double depth, double drop) {
        double proximity = 1 - Math.clamp(depth / drop, 0, 1);
        return 0.20 + 0.75 * proximity * proximity;
    }

    /** Coherent folds in the rotating cloud frame. A whole turn shares its seam at all detail levels. */
    static double folds(long seed, double turns, double radius) {
        double a = turns + 0.14 * radius;
        return 0.60 * FunnelGeometryE.vn(seed, a * 5, radius * 1.5, 5)
                + 0.28 * FunnelGeometryE.vn(seed + 11, a * 11, radius * 3, 11)
                + 0.12 * FunnelGeometryE.vn(seed + 29, a * 19, radius * 5, 19);
    }

    /** The much wider lowering turns more slowly than the neck, with the live vortex's handedness. */
    static double rotation(FunnelGeometry.Params p) {
        return (p.sense < 0 ? -1 : 1) * p.spin * 0.12;
    }

    /**
     * The lowest base of the decks the cloud map draws (stratus and stratocumulus low slabs, and the mid slab; nimbostratus is held in the
     * mid slab with the low base), or NaN when none has cover of at least {@link #MIN_COVER}. Fog and cumulus are no map deck.
     */
    public static double mapDeckBase(LayerStack s) {
        double base = Double.NaN;
        if ((s.lowType == LayerStack.STRATUS || s.lowType == LayerStack.STRATOCUMULUS) && s.lowCover >= MIN_COVER
                && Float.isFinite(s.lowBaseY)) {
            base = s.lowBaseY;
        }
        if (s.midCover >= MIN_COVER && Float.isFinite(s.midBaseY) && (Double.isNaN(base) || s.midBaseY < base)) {
            base = s.midBaseY;
        }
        return base;
    }

    /** The layers that write depth (the solid ones: neck, ropes, mound, cores, sheaths), so the cloud pass drawn later cannot cover them; the haze layers do not. */
    public static boolean writesDepth(int layer) {
        return layer == FunnelGeometry.BAND || layer == FunnelGeometry.ROPE || layer == FunnelGeometry.WALL
                || layer == FunnelGeometryE.CORE || layer == FunnelGeometryE.SHEATH;
    }

    /** The absolute Y of the funnel's top: the cell base, or the deck base less {@link #INTO_DECK} when that is lower; never under the minimum height. */
    public static double top(double cellBaseY, double groundY, double deckBaseY) {
        double top = cellBaseY;
        if (Double.isFinite(deckBaseY) && deckBaseY - INTO_DECK < top) {
            top = deckBaseY - INTO_DECK;
        }
        return Math.max(groundY + FunnelGeometryE.VISUAL_BASE_MIN, top);
    }

    /** One step of the smoothed deck base the funnel follows (the grid deck moves with the tornado; the funnel must not pop): 25 percent of the way a tick, a jump of over 60 blocks taken at once. */
    public static double follow(double current, double target) {
        if (Double.isNaN(target)) {
            return Double.NaN;
        }
        if (Double.isNaN(current) || Math.abs(target - current) > 60) {
            return target;
        }
        return current + 0.25 * (target - current);
    }
}
