package org.realisticworldgen.client;

/** R370. What water does to light, and what it carries, with no world in it.
 *
 *  THE LIGHT GOES WITH DEPTH. Daylight entering water is absorbed as it goes down, and not evenly: red first, within the
 *  first few metres, then green, and blue last, which is why the deep water is blue and then dark. The game's own water
 *  fog knows none of that -- it takes the biome's water colour and brightens it to full saturation once a player's
 *  eyes have adjusted, so thirty blocks down is the same bright blue as the top of a pond, over blocks the light engine
 *  has already made dark. {@link #light} is the share of the light left at a depth, per channel, each falling on its
 *  own scale and none below {@link #FLOOR}, because the floor of a Minecraft ocean is still a place a player builds.
 *  Under rock the light that reaches the water came in sideways, so a roof takes a share more off by how little sky
 *  light is left at the eye.
 *
 *  AND WITH WHAT IS SUSPENDED IN IT. Water carrying fine sediment is murky: a river over a mud bed in flood, a delta, a
 *  pond with a muddy bottom stirred up. Glacial meltwater carries rock flour, which is why a glacial lake is milky
 *  turquoise. A peat bog's water is tea-brown with tannin. Water over an upwelling is thick with plankton and goes
 *  green. Each of those shortens how far a player can see, which is {@link #end} -- only ever IN, never out -- and casts
 *  the fog toward its own colour.
 *
 *  THE SPECKS the game already floats in water are the particles of it, and they already take their light from their
 *  depth. What they did not do was answer what is IN the water: {@link #specks} keeps the game's full count where the
 *  water is carrying something, and thins them where it is clear. R399's last rule is why this thins the particle
 *  that is already there rather than adding a second one beside it.
 *
 *  {@code AtmosphereCheckMain} holds every promise here: the light never rises with depth, never falls below its floor,
 *  red goes before blue, murk never pushes the fog out, and the specks never exceed what the game spawns. */
public final class AirWater {
    private AirWater() {}
    /** Blocks of water over which blue, green and red fall to a third of what came in. */
    public static final double BLUE=62,GREEN=40,RED=20;
    /** The least share of the light the water is ever taken down to. */
    public static final double FLOOR=.32;
    /** How far a player can see in water as thick as it gets, in blocks. */
    public static final float MURK_END=10,MURK_START=0;
    /** The share of the game's own specks kept in water with nothing in it. */
    public static final double CLEAR_SPECKS=.4;

    /** The share of the light left at {@code depth} blocks under the surface, into r, g, b; {@code sky} is the sky light at
     *  the eye, 0 to 15, which only counts where the water is roofed. */
    public static void light(double depth,boolean roofed,int sky,double[] out) {
        double d=Math.max(0,depth);
        double roof=roofed?.45+.55*Math.clamp(sky,0,15)/15.0:1;
        out[0]=Math.max(FLOOR,Math.exp(-d*Math.log(3)/RED)*roof);
        out[1]=Math.max(FLOOR,Math.exp(-d*Math.log(3)/GREEN)*roof);
        out[2]=Math.max(FLOOR,Math.exp(-d*Math.log(3)/BLUE)*roof);
    }

    /** The fog's end, pulled in by how thick the water is, 0 to 1. Never pushed out. */
    public static float end(float end,double turbidity) {
        float by=(float)Math.clamp(turbidity,0,1);
        return Math.min(end,end+(MURK_END-end)*by);
    }
    public static float start(float start,double turbidity) {
        float by=(float)Math.clamp(turbidity,0,1);
        return Math.min(start,start+(MURK_START-start)*by);
    }

    /** The share of the game's own water specks to keep: all of them in water carrying anything much, fewer in clear. */
    public static double specks(double turbidity) {
        return Math.clamp(CLEAR_SPECKS+(1-CLEAR_SPECKS)*Math.clamp(turbidity,0,1)/.5,CLEAR_SPECKS,1);
    }

    /** How thick the water is, from what the bed round the player is made of and how fast the water is moving: fine
     *  sediment is only in the water while something keeps it up, so a still pond over mud is a little murky and a
     *  river over the same mud in spate is thick. Tannin is dissolved, and flour so fine it hardly settles, so neither
     *  waits on the flow. Each share is 0 to 1. */
    public static double turbidity(double fines,double tannin,double flour,double plankton,double flow) {
        double moving=Math.clamp(flow,0,1);
        double silt=Math.clamp(fines,0,1)*(.3+.7*moving);
        return Math.clamp(Math.max(Math.max(silt,.55*Math.clamp(tannin,0,1)),
                Math.max(.75*Math.clamp(flour,0,1)*(.6+.4*moving),.5*Math.clamp(plankton,0,1))),0,1);
    }
}
