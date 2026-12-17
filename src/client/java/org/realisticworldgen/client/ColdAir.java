package org.realisticworldgen.client;

import org.realisticworldgen.fabric.AtmosphereContent;

/** R368. Diamond dust in extreme cold and still air, with the halo it puts round the sun.
 *
 *  Water does not need a cloud to freeze. In air cold enough and still enough it goes straight from vapour to crystal,
 *  and the crystals hang almost weightless in it, glittering as they turn. It happens on the coldest, clearest, stillest
 *  mornings and on nothing else, so the conditions are the effect: {@link #BITTER} cold as the biome reads it, a wind
 *  under {@link #STILL}, no rain or snow falling, and sky over the player's head. All four together, which is why a
 *  player may cross a tundra a dozen times without seeing it and why the once they do is worth something.
 *
 *  THE HALO is the same crystals seen from the other side. A hexagonal ice prism turns light through twenty-two degrees
 *  at its minimum, so the glitter at twenty-two degrees from the sun is far brighter than the glitter anywhere else, and
 *  that ring is the halo. It is built with the very machinery {@link Rainbows} uses -- a cone of directions about a
 *  point in the sky -- because it is the same kind of object: a ring at a fixed angle from a light, standing in
 *  whatever water happens to be in the air.
 *
 *  So this class draws one thing twice: crystals scattered round the player, and crystals on a cone round the sun. */
final class ColdAir implements AirEffect {
    /** The angular radius of the halo, in degrees: the minimum deviation of a hexagonal ice prism. */
    static final double HALO=22.0;
    /** How cold the biome must be, on its own temperature scale, and how still the air. */
    static final float BITTER=-.10F;
    static final double STILL=.016;
    /** How far the scattered crystals reach, and how far off the halo's ring is drawn. */
    static final double REACH=20,SKY=90;

    private double strength;

    @Override public String name() {return "diamond dust";}
    @Override public double cap() {return 18;}

    /** Whether diamond dust is in the air round the player: all four of its conditions at once. {@link IceHalo} asks,
     *  because this effect already draws the halo in it, and one ring round the sun is the most there should ever be. */
    static boolean glittering(Air.State s) {
        return !s.underwater&&s.skyOpen&&s.rain<=.02F&&s.wind<=STILL&&s.temperature<=BITTER+.25F;
    }

    @Override public double want(Air.State s) {
        strength=0;
        if(!glittering(s)) return 0;
        // Colder and stiller is thicker; a biome only just cold enough gives a crystal here and there.
        strength=Math.clamp((BITTER+.25-s.temperature)/.55,0,1)*Math.clamp(1-s.wind/STILL,.15,1);
        if(strength<=.04) return 0;
        return 7*strength;
    }

    @Override public void emit(Air.State s,double share) {
        if(strength<=0||share<=0) return;
        int count=Air.count(s,share);
        var random=s.random;
        // The halo takes a third of what there is, and only while the sun is up to make one.
        boolean sun=s.sunUp&&s.sunY>.08;
        for(int i=0;i<count;i++) {
            if(sun&&i%3==0) halo(s,random);
            else scatter(s,random);
        }
    }

    /** A crystal somewhere in the air round the player. */
    private void scatter(Air.State s,net.minecraft.util.RandomSource random) {
        double x=s.x+(random.nextDouble()-.5)*2*REACH;
        double y=s.y+(random.nextDouble()-.35)*REACH*.9;
        double z=s.z+(random.nextDouble()-.5)*2*REACH;
        if(!Air.inSight(s,x,y,z)) return;
        if(!s.level.getBlockState(s.scratch.set((int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z))).isAir()) return;
        Air.draw(s,AtmosphereContent.GLINT,x,y,z,s.windX*.6,strength*.8,s.windZ*.6);
    }

    /** A crystal on the ring twenty-two degrees from the sun, where the light it bends piles up. */
    private void halo(Air.State s,net.minecraft.util.RandomSource random) {
        var d=RainbowGeometry.direction(s.sunX,s.sunY,s.sunZ,random.nextDouble()*Math.PI*2,Math.toRadians(HALO));
        if(d[1]<.02) return;
        double range=SKY*(.7+.6*random.nextDouble());
        double x=s.x+d[0]*range,y=s.y+d[1]*range,z=s.z+d[2]*range;
        if(!Air.inSight(s,x,y,z)) return;
        Air.draw(s,AtmosphereContent.GLINT,x,y,z,0,Math.min(1,strength*1.6),0);
    }
}
