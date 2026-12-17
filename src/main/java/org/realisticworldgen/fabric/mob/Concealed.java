package org.realisticworldgen.fabric.mob;

/** MORE FAUNA (design/more-fauna/G0.md 0, RUN4 G6). An animal that can lie hidden: a pike holding in the weeds, a lynx in cover.
 *  While {@link #concealed()} is true, a {@link Mind} counts it as no threat unless it stands within {@link #seenWithin()}
 *  blocks (see {@link Mind#hiddenFrom}); a minnow swims past the pike's weed bed until it is nearly on it. The animal
 *  decides when it is concealed; the Mind only reads it. */
public interface Concealed {
    /** Whether the animal is lying hidden right now. */
    boolean concealed();
    /** How close, in blocks, something must come before it sees the animal anyway. */
    default double seenWithin() {return 1;}
}
