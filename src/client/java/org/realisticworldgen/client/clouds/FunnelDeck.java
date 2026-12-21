package org.realisticworldgen.client.clouds;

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
