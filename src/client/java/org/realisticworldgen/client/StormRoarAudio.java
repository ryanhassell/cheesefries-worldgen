package org.realisticworldgen.client;

/** The gain and the rates of the blizzard and sandstorm roars, with no game types so they can be checked outside the game.
 *
 *  A roar is a loop that swells with how strong the storm is where the player stands, is hushed indoors and is silent
 *  underground. Its grains are one-shots thrown at the player at a rate the storm sets. */
final class StormRoarAudio {
    /** The loudest a roar loop may be, at a storm's full strength, under open sky. It rides on top of the wind bed, which
     *  is already loud in a gale, so the roar adds about a quarter to it rather than saturating the weather channel. */
    static final double LOUDEST=.3;
    /** How much a roar is hushed under a roof. */
    static final double INDOOR=.3;
    /** Grain attempts a second at full strength, before spacing. */
    static final double BLIZZARD_GRAINS_PER_SECOND=1.5,SAND_GRAINS_PER_SECOND=.45;
    static final float SAND_GAIN=.075F,SAND_MIN_PITCH=.65F;

    /** The longest grain is 0.69 s before pitch adjustment. Keep even the slowest
     *  playback clear of the next hit, including when a front flickers in and out. */
    static final class SandGrains {
        static final int MIN_GAP=32;
        private long epoch,lastTick,lastPlay;
        private boolean played;

        boolean play(long levelEpoch,long tick,double strength,double roll) {
            if(epoch!=levelEpoch||tick<lastTick)played=false;
            epoch=levelEpoch;
            lastTick=tick;
            if(played&&tick-lastPlay<MIN_GAP)return false;
            if(!(roll<grainChance(strength,SAND_GRAINS_PER_SECOND)))return false;
            played=true;
            lastPlay=tick;
            return true;
        }
    }
    /** Ticks in a second, for turning a per-second rate into a per-tick chance. */
    static final double TICKS_PER_SECOND=20;
    private StormRoarAudio() {}

    /** The loop's volume for a storm of {@code strength}, 0 to 1. Zero underground; a roof hushes it. */
    static double target(double strength,boolean skyOpen,boolean underground) {
        if(underground||!(strength>0))return 0;
        double volume=LOUDEST*Math.clamp(strength,0,1);
        return skyOpen?volume:volume*INDOOR;
    }

    /** The chance, per tick, that a grain is thrown at the player: {@code perSecond} at full strength, nothing at none. */
    static double grainChance(double strength,double perSecond) {
        if(!(strength>0))return 0;
        return Math.clamp(perSecond*Math.clamp(strength,0,1)/TICKS_PER_SECOND,0,1);
    }
}
