package org.realisticworldgen.client;

/** R368. Where the light an ice crystal bends goes, with no world in it.
 *
 *  Cloud that is cold enough is not water but ice, and ice cloud is made of hexagonal prisms. Light passing in through
 *  one side face of a prism and out through the next but one has gone through a sixty-degree wedge of ice, and a wedge
 *  piles the light it bends up at its MINIMUM DEVIATION -- {@code 2 asin(n sin 30) - 60}, which for ice at n = 1.31 is
 *  21.8 degrees. Crystals tumbling every way put that light on a ring round the sun: the 22-degree halo, with its red
 *  edge on the inside, because red is bent least.
 *
 *  SUN DOGS are the same wedge in PLATES, which fall flat like leaves and so hold their prism axes vertical. Light from a
 *  sun on the horizon crosses such a wedge square on, and comes out at the same 21.8 degrees -- but only sideways, so
 *  instead of a ring there are two bright spots level with the sun, one each side. Light from a sun that stands higher
 *  crosses the wedge on a slant, and a slanted ray sees a denser prism: Bravais' index {@code sqrt(n^2 - sin^2 h) / cos h}
 *  takes the place of n. So the dogs move OUT from the halo as the sun climbs, and past about sixty-one degrees no ray
 *  gets through the wedge at all and there are none. That is a sentence of physics a player can check against the sky,
 *  and it is why this is computed rather than drawn at a fixed angle: {@code AtmosphereCheckMain} holds all of it.
 *
 *  Nothing here knows a block, a particle or a cloud. */
public final class AirHalo {
    private AirHalo() {}
    /** The refractive index of ice in visible light, and the wedge angle between alternate side faces of its prism. */
    public static final double ICE=1.31,WEDGE=Math.toRadians(60);

    /** The 22-degree halo's radius, in radians: the wedge's minimum deviation. */
    public static double halo() {return deviation(ICE);}

    /** A sixty-degree wedge's minimum deviation for an index, in radians, or NaN where no ray gets through it. */
    static double deviation(double index) {
        double s=index*Math.sin(WEDGE/2);
        if(!(s<1)) return Double.NaN;
        return 2*Math.asin(s)-WEDGE;
    }

    /** How far round from the sun a sun dog stands, in radians of azimuth, for a sun at this elevation in radians; NaN
     *  where the sun is too high for plates to make one. */
    public static double parhelion(double elevation) {
        double c=Math.cos(elevation),s=Math.sin(elevation);
        if(!(c>1e-6)) return Double.NaN;
        return deviation(Math.sqrt(ICE*ICE-s*s)/c);
    }

    /** The highest sun, in radians, that still has sun dogs: where Bravais' index makes the wedge's half-angle total. */
    public static double highest() {return Math.asin(Math.sqrt((4-ICE*ICE)/3));}

    /** The unit direction of the sun dog on one side ({@code side} is +1 or -1), for a unit vector toward the sun; null
     *  when there is none. It stands at the sun's own elevation, turned round the vertical. */
    public static double[] dog(double sunX,double sunY,double sunZ,int side) {return dog(sunX,sunY,sunZ,side,0);}

    /** The same, a further {@code beyond} radians of arc out from the sun along the horizontal: where the MIDDLE of a
     *  patch whose red edge is the dog goes. */
    public static double[] dog(double sunX,double sunY,double sunZ,int side,double beyond) {
        double level=Math.hypot(sunX,sunZ);
        if(level<1e-6||sunY<=0) return null;
        double turn=parhelion(Math.atan2(sunY,level));
        if(Double.isNaN(turn)) return null;
        turn+=beyond/level;
        double hx=sunX/level,hz=sunZ/level,c=Math.cos(turn),s=Math.sin(turn)*Math.signum(side);
        return new double[]{(hx*c-hz*s)*level,sunY,(hz*c+hx*s)*level};
    }
}
