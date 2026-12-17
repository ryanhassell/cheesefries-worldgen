package org.realisticworldgen.client;

/** R368. The arithmetic of a shaft of daylight, with no world in it.
 *
 *  {@link SunShafts} reads the blocks and decides where the holes are; everything about the SHAPE of the light -- where
 *  the beam enters, which way it leans, how far it gets before it lands, and where in its cone a speck of dust may be --
 *  lives here, behind a {@link Solid} that answers one question about one block. That separation is what lets the beam be
 *  drawn offline against a roof with a hole in it and looked at (see {@code SunShaftPreviewMain}), instead of being
 *  believed because the numbers seemed reasonable. The game and the preview run the same code.
 *
 *  The geometry is a ray, not a cone: a beam is the sun's own rays through an opening, so it leaves the hole travelling
 *  along MINUS the direction of the sun and stops at the first block it meets. The widening is the small extra -- the sun
 *  is half a degree across and the air scatters what passes through it -- and is applied as a cone about that ray, from
 *  {@link #NARROW} of the hole's radius where it enters to a little over it where it lands. */
public final class SunShaftGeometry {
    private SunShaftGeometry() {}
    /** The longest beam drawn, the step it is cast in, and how far up the sun's ray must be clear for the hole to be lit
     *  at all. A deep collapse is dark until the sun comes over it, which is the whole point of standing in one at noon. */
    public static final int REACH=56,SKY_CHECK=14;
    public static final double STEP=1.4,SKY_STEP=1.2;
    /** How much wider the prism of light is where it lands than where it entered. The sun is half a degree across and
     *  the air scatters a little of what passes through it, so a beam softens as it travels -- but only a little: a beam
     *  that fans out is a searchlight, and a hole in a roof does not make one. */
    public static final double SPREAD=.38;

    /** One block's opacity to light. True where light stops. */
    public interface Solid {boolean at(int x,int y,int z);}

    /** R368, R383. The three things the hole test reads off a world: where a column's sky begins COUNTING LEAVES (the
     *  first free block over it, which is what {@code Level.getHeight(MOTION_BLOCKING)} answers), whether a block is
     *  air, and the sky light at a block. */
    public interface Columns {
        int surface(int x,int z);
        boolean air(int x,int y,int z);
        int sky(int x,int y,int z);
    }
    /** A hole in a roof: its column, the first free block over its floor, the first free block over the roof round it,
     *  and how wide it is. */
    public record Hole(int x,int z,int floor,int roof,int radius) {}
    /** How far below its neighbours' a column's sky must begin before it is a hole in a roof: three is a ledge, six is
     *  a hole a beam can stand in. How far out the neighbours are read. And the sky light at which the air beside a
     *  beam counts as dark: full sky is fifteen, six is deep shade. */
    public static final int DROP=6,AROUND=7,DARK=6;

    /** Whether a column is a hole in a roof with dark beside it -- a tiankeng's collapse, a cave mouth, a gap in a
     *  canopy, a slot canyon's sky -- and how wide the hole is; null where it is not. {@code eyeY} is the player's block,
     *  and holes far above or below it are not looked at.
     *
     *  Written against {@link Columns} rather than a level so that {@code AtmosphereCheckMain} can build the places it
     *  must answer for -- a plain, a slot canyon open to the sky, a slot roofed with a gap in its roof -- and ask. */
    public static Hole hole(Columns world,int x,int z,int eyeY) {
        int floor=world.surface(x,z);
        // Open country, a hillside and a plain roof are thrown out by four more reads: a hole is a column whose sky
        // starts well below its neighbours', which is exactly what a collapse, a cave mouth and a canopy gap are.
        int roof=Math.max(world.surface(x+AROUND,z),world.surface(x,z+AROUND));
        roof=Math.max(roof,Math.max(world.surface(x-AROUND,z),world.surface(x,z-AROUND)));
        if(roof-floor<DROP) return null;
        if(floor>eyeY+48||floor<eyeY-64) return null;
        int depth=Math.min(REACH,roof-floor);
        // The air under the hole must be air, and the air beside it must have lost the sky: a lit column with daylight
        // all round it is a clearing, not a shaft, and drawing a beam in it would be drawing light in the open.
        int mid=floor+depth/2;
        if(!world.air(x,mid,z)) return null;
        int dark=0;
        if(world.sky(x+5,mid,z)<=DARK) dark++;
        if(world.sky(x-5,mid,z)<=DARK) dark++;
        if(world.sky(x,mid,z+5)<=DARK) dark++;
        if(world.sky(x,mid,z-5)<=DARK) dark++;
        if(dark<2) return null;
        // How wide the hole is, measured outward until the roof closes over, along BOTH axes and the narrower taken. A
        // narrow hole makes a narrow beam, and a slot canyon running east-west is two blocks wide however far it runs:
        // measured along X alone, as this once was, it came out ten.
        int radius=1;
        while(radius<10&&world.surface(x+radius,z)<=floor+2&&world.surface(x-radius,z)<=floor+2) radius++;
        int across=1;
        while(across<radius&&world.surface(x,z+across)<=floor+2&&world.surface(x,z-across)<=floor+2) across++;
        return new Hole(x,z,floor,roof,Math.min(radius,across));
    }

    /** A beam: where it enters, the unit direction it travels, how far it gets, the radius of its cone at the hole and
     *  how strongly it is lit. */
    public record Beam(double x,double y,double z,double dx,double dy,double dz,double length,double radius,double strength) {
        /** The point where the light lands. */
        public double[] landing() {return new double[]{x+dx*length,y+dy*length,z+dz*length};}
    }

    /** Whether the sun can see this hole: the ray toward the sun must leave the opening without meeting anything. */
    public static boolean lit(Solid solid,double x,double y,double z,double sunX,double sunY,double sunZ) {
        for(int i=1;i<=SKY_CHECK;i++) {
            double t=i*SKY_STEP;
            if(solid.at(floor(x+sunX*t),floor(y+sunY*t),floor(z+sunZ*t))) return false;
        }
        return true;
    }

    /** The beam from one hole, or null where the sun cannot reach it or the light lands at once. {@code floor} is the
     *  lowest y worth reaching, so a beam does not go on being cast down a shaft the player cannot see the bottom of. */
    public static Beam cast(Solid solid,double x,double y,double z,double radius,int floor,
                            double sunX,double sunY,double sunZ,double strength) {
        if(!lit(solid,x,y,z,sunX,sunY,sunZ)) return null;
        double dx=-sunX,dy=-sunY,dz=-sunZ;
        double length=0;
        for(int i=1;i<=REACH/STEP;i++) {
            double t=i*STEP;
            if(y+dy*t<floor-2) break;
            if(solid.at(floor(x+dx*t),floor(y+dy*t),floor(z+dz*t))) break;
            length=t;
        }
        if(length<4) return null;
        return new Beam(x,y,z,dx,dy,dz,length,radius,strength);
    }

    /** A point inside the prism of light. {@code t} is how far along it, 0 to 1; {@code angle} and {@code unit} place
     *  the point on the OPENING, {@code unit} being a fraction of the hole's radius taken as the square root of a uniform
     *  draw so the disc fills evenly rather than crowding its middle.
     *
     *  The volume is a prism, not a cone about the ray, and that is the whole correction: the light that gets in is the
     *  light that passes through the HOLE, so a point starts on the hole itself -- a horizontal disc lying in the roof --
     *  and then travels along the sun's direction. The cross-section that falls out of that is an ellipse squashed along
     *  the lean, which is what a low sun through a round opening really makes, and no part of the beam can ever stand
     *  above the roof it came through. An earlier version spread points perpendicular to the ray instead, and at a low
     *  sun that put half the dust in the open sky over the roof, which is what the offline preview was built to catch. */
    public static double[] point(Beam beam,double t,double angle,double unit) {
        double r=beam.radius*unit*(1+SPREAD*t);
        double along=t*beam.length;
        return new double[]{beam.x+Math.cos(angle)*r+beam.dx*along,beam.y+beam.dy*along,beam.z+Math.sin(angle)*r+beam.dz*along};
    }

    /** The unit vector toward the sun for a sun angle in degrees, the way the sky renderer turns it: zero is noon and the
     *  sun stands overhead, a quarter turn back puts it on the +X horizon, and +X is east. */
    public static double[] sun(double degrees) {
        double a=Math.toRadians(degrees);
        return new double[]{-Math.sin(a),Math.cos(a),0};
    }
    private static int floor(double v) {return (int)Math.floor(v);}
}
