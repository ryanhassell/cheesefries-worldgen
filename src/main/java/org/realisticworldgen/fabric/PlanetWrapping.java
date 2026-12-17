package org.realisticworldgen.fabric;

/** Edge wrapping for the WRAPPED topology: an entity leaving one side of the planet arrives at the other.
 *
 *  The terrain either side of the seam is already the SAME ground — the sampler folds any coordinate back
 *  into the planet before it reads anything, and opposite edges are verified to agree in the macro fields —
 *  so this does not have to make the world continuous. It only has to keep coordinates inside the planet,
 *  which is what makes the world finite rather than an endlessly repeating copy of itself, and what keeps a
 *  map, a compass and a stored position meaningful.
 *
 *  Facing and motion are preserved deliberately. A player walking east across the seam must still be
 *  walking east afterwards: a wrap that reset either would read as being thrown across the world rather
 *  than as continuing to walk, and would make the seam a place players avoid. */
public final class PlanetWrapping {
    private PlanetWrapping() {}
    /** Wrapping is applied a little BEYOND the edge, not exactly at it.
     *
     *  Exactly at the edge an entity standing still on the boundary would wrap every tick, flickering
     *  between two positions forever. The margin means an entity has to genuinely cross before it is moved,
     *  and it is far smaller than a chunk so no terrain beyond the planet is ever needed. */
    private static final double MARGIN = PlanetSeams.MARGIN;
    // The tick handler that applies this fold lives in PlanetSeams, shared with the cube. It replaced one here
    // that teleported players with an absolute velocity of zero — the client owns a player's motion, so the
    // server-side restore that followed never reached it and every player stopped dead at the seam — and that
    // moved passengers and their vehicles separately, in whatever order the level listed them.
    /** Folds a coordinate back into [-span/2, span/2), once it is past the edge by the margin. */
    public static double wrap(double value,double span) {
        double half=span*.5;
        if(value>=-half-MARGIN&&value<half+MARGIN) return value;
        return value-span*Math.floor((value+half)/span);
    }
}
