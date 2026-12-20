package org.realisticworldgen.client;

import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.planet.Noise;

/** R377. Skeins of migrating birds across an autumn dawn.
 *
 *  This is the smallest effect in the lane and one of the most worth having, because it is the only one that says the
 *  world is going on somewhere else. A skein is a line of birds crossing the sky, high, at first light, in autumn, and
 *  GOING THE SAME WAY EVERY YEAR -- which is the whole point: the heading comes from the planet's own latitude, so birds
 *  go toward the equator in the autumn wherever on the planet a player is standing, and a player who works that out has
 *  learned which way south is from watching the sky.
 *
 *  A skein is laid all at once as a line of {@link SkeinParticle}s strung out behind a leader, each with its own place in
 *  the line and its own wingbeat phase, so the beat runs raggedly down it. They fly on and out of the sky. It happens at
 *  most once in a while, and only when a player is out under the open sky at the right hour of the right season, which
 *  is exactly as rare as it should be. */
final class Skeins implements AirEffect {
    /** The hours a skein flies in: the last of the dark and the first of the light. */
    static final int FROM=22600,TO=1200;
    /** How high they cross, how long a line is, and how far off one is laid. */
    static final double HEIGHT=60,SPACING=3.2,RANGE=90;
    static final int SHORTEST=900,LONGEST=4200,BIRDS=26;

    private long levelEpoch,lastTick=Long.MIN_VALUE,due=Long.MIN_VALUE;
    private boolean laying;

    @Override public String name() {return "skeins";}
    @Override public double cap() {return 30;}

    @Override public double want(Air.State s) {
        if(levelEpoch!=s.levelEpoch||s.time<lastTick) due=Long.MIN_VALUE;
        levelEpoch=s.levelEpoch;
        lastTick=s.time;
        laying=false;
        if(s.underwater||!s.skyOpen||s.rain>.25F) return 0;
        boolean hour=s.timeOfDay>=FROM||s.timeOfDay<=TO;
        float autumn=AirWind.autumn(s.season);
        if(!hour||autumn<.35F) return 0;
        if(due==Long.MIN_VALUE) due=s.time+SHORTEST;
        if(s.time<due) return 0;
        due=s.time+SHORTEST+s.random.nextInt(LONGEST-SHORTEST);
        if(s.random.nextFloat()>autumn) return 0;
        laying=true;
        return BIRDS;
    }

    @Override public void emit(Air.State s,double share) {
        if(!laying||share<=0) return;
        int birds=Air.count(s,share);
        if(birds==0) return;
        var random=s.random;
        // Toward the equator: that is what autumn migration IS, and the planet's own latitude is what says which way
        // that is from here.
        double poleward=AirWind.latitude(s)>=0?-1:1;
        double drift=Noise.value(9131,Math.floor(s.dayTime/24000.0),0,0);
        double headingX=drift*.55,headingZ=poleward;
        double length=Math.hypot(headingX,headingZ);
        headingX/=length;headingZ/=length;
        // The skein starts off to one side and crosses; the line trails back along the heading in a shallow V.
        double startX=s.x-headingX*RANGE+headingZ*RANGE*.5;
        double startZ=s.z-headingZ*RANGE-headingX*RANGE*.5;
        double y=s.y+HEIGHT+random.nextDouble()*40;
        double speed=.085+random.nextDouble()*.04;
        for(int i=0;i<birds;i++) {
            // A V: each bird a little behind and a little to the side of the one in front, with the side alternating.
            double back=i*SPACING,side=(i%2==0?1:-1)*((i+1)/2)*SPACING*.55;
            double x=startX-headingX*back+headingZ*side;
            double z=startZ-headingZ*back-headingX*side;
            Air.draw(s,AtmosphereContent.BIRD,x,y+(random.nextDouble()-.5)*2,z,
                    headingX*speed,i/(double)birds,headingZ*speed);
        }
    }
}
