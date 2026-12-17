package org.realisticworldgen.client;

/** R376. The arithmetic of a layer of heavy air lying on the ground, kept where it can be checked.
 *
 *  A limnic lake's carbon dioxide is the one thing in this mod's air that KILLS, so the promise its haze makes is not
 *  an aesthetic one. Two numbers carry it and both live here, away from {@link GasHaze}, which names the mod's biomes
 *  and so cannot be loaded outside the game at all:
 *
 *  THE BODY. {@link #body} says how high in the layer a mote stands, and its whole contract is that the answer is
 *  never below the floor and NEVER ABOVE THE TOP. A mote drawn over the top would be haze standing in air that does
 *  not hurt, which teaches a player the wrong edge and is worse than drawing nothing; a mote drawn under the floor is
 *  inside the rock. Between those it is weighted low, because the gas is heavy and a layer that is evenly filled reads
 *  as a cloud hanging over the ground rather than as something lying on it.
 *
 *  THE SKIN. A gas pool has a surface, and the surface is what makes it legible from OUTSIDE -- from the rim above it,
 *  which is where a player meets one before they walk into it. {@link #skin} is the share of a column's motes that
 *  stand at that top face rather than in the body, and it is larger where the layer is SHALLOW: the deep middle
 *  already reads as milky from any angle, while the thin skirt at the edge -- the part that decides where a player
 *  stops walking -- would otherwise show a mote every few seconds and nothing else. So the edge is drawn as an edge.
 *
 *  Neither function knows what a particle is, and that is deliberate: {@code AtmosphereCheckMain} exercises both. */
public final class AirLayer {
    private AirLayer() {}

    /** How strongly a mote is pulled to the floor of the layer. Above one, low is likelier than high. */
    static final double WEIGHT=1.7;
    /** The share of a column's motes spent on the top face at its shallowest and at its deepest. */
    static final double SKIN_SHALLOW=.62,SKIN_DEEP=.16;
    /** The depth, in blocks, at which the skin has fallen to {@link #SKIN_DEEP}. */
    static final double SKIN_FULL=6;

    /** The height of one mote within a layer {@code depth} blocks deep, from a roll in [0,1).
     *
     *  Never negative, never above {@code depth}, and weighted toward the floor. */
    public static double body(double depth,double roll) {
        if(!(depth>0)) return 0;
        double at=depth*Math.pow(Math.clamp(roll,0,1),WEIGHT);
        // Clamped rather than trusted: this is the line that says a mote cannot stand in air that will not hurt.
        return Math.clamp(at,0,depth);
    }

    /** The share of a column's motes that belong at the layer's top face rather than in its body, 0 to 1. */
    public static double skin(double depth) {
        double t=Math.clamp(depth/SKIN_FULL,0,1);
        return SKIN_SHALLOW+(SKIN_DEEP-SKIN_SHALLOW)*t;
    }
}
