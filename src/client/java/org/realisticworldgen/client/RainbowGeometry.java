package org.realisticworldgen.client;

/** R368. Where a rainbow actually is, with no world in it.
 *
 *  A rainbow is not in the sky: it is a direction. Sunlight entering a drop of water is refracted, reflected once off the
 *  back of the drop and refracted out again, and the geometry of that path piles the outgoing light up at about 42
 *  degrees from the direction the light came from -- 42.4 for red, 40.6 for violet, which is why the bow has red
 *  outside. So the bow a player sees is the circle of directions {@link #RED} to {@link #VIOLET} degrees away from the
 *  ANTISOLAR POINT, the point directly opposite the sun from their own eye, and it stands wherever there is water in the
 *  air along those directions: in falling rain, or in the spray at the foot of a waterfall.
 *
 *  Three things follow from that and are the whole reason to compute it rather than hang a texture in the sky. The sun
 *  must be BEHIND the player, because the antisolar point is behind them by definition. The bow RISES as the sun sets:
 *  with the sun on the horizon the antisolar point is on the opposite horizon and half the circle stands above ground,
 *  and with the sun above 42 degrees the whole circle is underground and there is no bow at all, which is why rainbows
 *  are a morning and evening thing. And it MOVES WITH THE PLAYER, because it is a direction and not a place; two players
 *  standing apart see two bows.
 *
 *  Everything here is arithmetic, so {@code RainbowPreviewMain} draws it offline against a horizon and it can be looked
 *  at rather than trusted. */
public final class RainbowGeometry {
    private RainbowGeometry() {}
    /** The angular radius of the bow, in degrees, at its red rim and its violet rim. */
    public static final double RED=42.4,VIOLET=40.6;
    /** The middle of the band, in radians. */
    public static final double RADIUS=Math.toRadians((RED+VIOLET)/2);
    /** The angular size of one patch of the bow, in radians: about two and a half degrees, which is the width of the
     *  band itself plus a little. One patch carries the WHOLE spectrum across it, so an arc is closed by seventy of them
     *  rather than by hundreds.
     *
     *  A first build drew the bow as five rings of round single-coloured blobs instead, to avoid having to turn anything.
     *  The offline sheet killed it: round blobs wide enough to close the arc at an affordable count are far wider than
     *  the two-degree band, so all five colours overlapped into a pale beaded white line. A bow's spectrum cannot be laid
     *  out in space at this scale -- it has to be inside one turned quad, which is what {@link RainbowParticle} does. */
    public static final double PATCH=.045;
    /** Above this sun elevation the whole circle is below the horizon and there is no bow to see. Its cosine is the
     *  bow's own radius, which is the entire content of the statement. */
    public static final double HIGHEST_SUN=Math.sin(RADIUS);

    /** A direction on the bow's middle, as a unit vector, for an antisolar direction and an azimuth round it. */
    public static double[] direction(double ax,double ay,double az,double azimuth) {
        return direction(ax,ay,az,azimuth,RADIUS);
    }
    /** A direction at a given angular radius from the antisolar direction: one ring of the bow. */
    public static double[] direction(double ax,double ay,double az,double azimuth,double radius) {
        // An orthonormal pair across the antisolar direction. Built against whichever world axis the antisolar direction
        // leans on least, so the cross product is never degenerate at any hour.
        double hx=Math.abs(ay)<.9?0:1,hy=Math.abs(ay)<.9?1:0;
        double ux=ay*0-az*hy,uy=az*hx-ax*0,uz=ax*hy-ay*hx;
        double ul=Math.sqrt(ux*ux+uy*uy+uz*uz);
        ux/=ul;uy/=ul;uz/=ul;
        double vx=ay*uz-az*uy,vy=az*ux-ax*uz,vz=ax*uy-ay*ux;
        double c=Math.cos(radius),s=Math.sin(radius),ca=Math.cos(azimuth),sa=Math.sin(azimuth);
        return new double[]{ax*c+(ux*ca+vx*sa)*s,ay*c+(uy*ca+vy*sa)*s,az*c+(uz*ca+vz*sa)*s};
    }

    /** The direction across the band, away from the antisolar point: the axis the spectrum runs along, red outward.
     *  It is the part of the antisolar direction that lies across the line of sight, turned round. */
    public static double[] outward(double ax,double ay,double az,double dx,double dy,double dz) {
        double dot=ax*dx+ay*dy+az*dz;
        double ox=dx*dot-ax,oy=dy*dot-ay,oz=dz*dot-az;
        double l=Math.sqrt(ox*ox+oy*oy+oz*oz);
        if(l<1e-9) return new double[]{0,1,0};
        return new double[]{ox/l,oy/l,oz/l};
    }

    /** How bright the bow is, 0 to 1, for a sun at this elevation. Strongest with the sun low, gone by the time the sun
     *  is higher than the bow's own radius, and gone again at the very horizon where there is no light left to bend. */
    public static double brightness(double sunY) {
        if(sunY<=.015||sunY>=HIGHEST_SUN) return 0;
        double t=1-sunY/HIGHEST_SUN;
        return Math.min(1,t*t*1.25)*Math.min(1,sunY/.08);
    }

    /** The near intersection of a ray with a sphere, or -1 for a miss: how a bow in a waterfall's spray finds the drops
     *  it is standing in. */
    public static double hit(double ex,double ey,double ez,double dx,double dy,double dz,
                             double cx,double cy,double cz,double radius) {
        double px=ex-cx,py=ey-cy,pz=ez-cz;
        double b=px*dx+py*dy+pz*dz,c=px*px+py*py+pz*pz-radius*radius;
        double disc=b*b-c;
        if(disc<0) return -1;
        double root=Math.sqrt(disc),near=-b-root;
        return near>0?near:(-b+root>0?0:-1);
    }
}
