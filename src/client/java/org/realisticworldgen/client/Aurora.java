package org.realisticworldgen.client;

import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.planet.Noise;

/** R368. Aurora over polar skies on clear nights: curtains, not a texture.
 *
 *  WHERE. High latitudes and nowhere else, because the particles that make an aurora are steered into the atmosphere by
 *  the planet's own field and arrive in a ring round the poles. {@link AirWind} already derives latitude from the world
 *  border the server syncs, so this asks the same question the trade winds do and gets an answer that agrees with them:
 *  above {@link #LATITUDE} the display is possible, and it strengthens toward the pole.
 *
 *  WHEN. Night, clear sky, and sky over the player's head. An aurora in daylight is invisible, one under cloud is
 *  hidden, and one seen from inside a cave is nonsense.
 *
 *  WHAT. A ROW of folds rather than a sheet: the effect lays {@link AuroraParticle}s along a line drawn across the
 *  northern (or southern) sky, each one carrying how far along the row it stands, so the brightness travels down the
 *  curtain as a wave instead of every fold flickering on its own. Looking along the row a player sees a narrow bright
 *  band; looking across it, a broad sheet. That is what a curtain does, and it is the reason the folds are laid on a
 *  line at all.
 *
 *  The row's own shape wanders over minutes, from the same value noise the planet is built from, so the curtain snakes
 *  the way a real one does rather than standing straight. */
final class Aurora implements AirEffect {
    /** How far from the equator the display begins, on the model's own -1 to 1 latitude. */
    static final double LATITUDE=.62;
    /** How far off the curtain hangs and how high it stands. Far enough to be sky, near enough to have folds in it. */
    static final double RANGE=150,HEIGHT=90,SPAN=260;

    private double strength;

    @Override public String name() {return "aurora";}
    @Override public double cap() {return 10;}

    @Override public double want(Air.State s) {
        strength=0;
        if(s.underwater||!s.skyOpen||s.night<.85F||s.rain>.06F) return 0;
        double latitude=Math.abs(AirWind.latitude(s));
        if(latitude<LATITUDE) return 0;
        // Stronger toward the pole, and stronger on some nights than others: the sun's own weather, which the client can
        // only stand in for, here a slow wander keyed to the day so a whole night is quiet or a whole night is alight.
        double polar=Math.clamp((latitude-LATITUDE)/(1-LATITUDE),0,1);
        double night=Noise.value(9109,Math.floor(s.dayTime/24000.0),0,0)*.5+.5;
        strength=polar*Math.clamp(night*1.5-.35,0,1);
        if(strength<=.05) return 0;
        return 3.5*strength;
    }

    @Override public void emit(Air.State s,double share) {
        if(strength<=0||share<=0) return;
        int count=Air.count(s,share);
        var random=s.random;
        // The curtain hangs poleward: north in the northern half of the planet, south in the southern.
        double poleward=AirWind.latitude(s)>=0?1:-1;
        for(int i=0;i<count;i++) {
            double along=random.nextDouble()*2-1;
            // The row's own wander, slow enough that the curtain snakes over minutes rather than shimmering.
            double snake=Noise.value(9113,along*3,s.time/900.0,0)*28;
            double x=s.x+along*SPAN*.5+snake;
            double z=s.z+poleward*(RANGE+snake*.6);
            double y=s.y+HEIGHT+Noise.value(9127,along*4,s.time/1200.0,0)*22;
            if(!Air.inSight(s,x,y,z)) continue;
            Air.draw(s,AtmosphereContent.AURORA,x,y,z,along,strength,0);
        }
    }
}
