package org.realisticworldgen.client;

import java.util.List;

public final class AirThrows {
    private AirThrows() {}

    // ---------------------------------------------------------------- the blow

    /** One kind of blow: how high it stands, how wide it is at the base and at its widest, how many puffs make it and
     *  how many drops fall back round its foot.
     *
     *  A HUMPBACK'S blow is the one R378 names: a single BUSHY column three to four metres tall, narrow where it leaves
     *  the blowhole and ballooning above, rounded at the top. An ORCA'S is the same act at a third of the size -- low,
     *  and gone quickly -- and a pod's read as a row of small puffs going up together. */
    public record Blow(double height,double base,double widest,int puffs,int drops) {
        public int particles() {return puffs+drops;}
    }
    public static final Blow HUMPBACK=new Blow(3.6,.35,2.4,18,6),ORCA=new Blow(1.7,.25,1.0,8,2);
    /** The drag on a blow's puff, per tick. A blow is a jet that STOPS: out of the blowhole hard, standing at its height
     *  in half a second, and then hanging. So the puff's speed falls by a fifth every tick, and the height it reaches is
     *  its first speed over one fifth. */
    public static final double BLOW_DRAG=.80;
    /** How long a puff hangs, and how big it is, from the speed it went up at: the fastest puffs are the top of the
     *  column, and the top of a blow is its biggest and longest-lived part. */
    public static final double BLOW_LIFE=26,BLOW_LIFE_PER_RISE=70,BLOW_SIZE=.30,BLOW_SIZE_PER_RISE=1.5;
    /** How far the wind leans a blow, in the ticks of wind its puffs are given, and the most it may lean in blocks. */
    public static final double WIND_TICKS=40,MOST_LEAN=2.5;

    /** How wide a blow is at fraction {@code f} of its height: the stalk out of the blowhole, the balloon over it, and
     *  a rounded top, which is what "bushy" is. */
    public static double width(Blow blow,double f) {
        f=Math.clamp(f,0,1);
        double swell=Math.pow(Math.sin(Math.PI/2*Math.min(1,f/.7)),1.5);
        double round=1-.25*Math.pow(Math.max(0,(f-.8)/.2),2);
        return blow.base+(blow.widest-blow.base)*swell*round;
    }

    /** One puff of a blow, from three uniform draws: which height it goes to ({@code u}, biased up into the bush), how
     *  far out ({@code v}) and which way ({@code w}). Returns {dx, dy, dz, f}: the speed it leaves the blowhole at and
     *  the fraction of the column it is going to. Under {@link #BLOW_DRAG} a puff given speed {@code s} travels
     *  {@code s/(1-drag)}, so the speed IS the place it ends up. */
    public static double[] puff(Blow blow,double u,double v,double w,double windX,double windZ) {
        double f=Math.sqrt(u);
        double carry=1-BLOW_DRAG;
        double radius=width(blow,f)/2*Math.sqrt(v);
        double angle=w*Math.PI*2;
        double leanX=windX*WIND_TICKS,leanZ=windZ*WIND_TICKS,lean=Math.hypot(leanX,leanZ);
        if(lean>MOST_LEAN) {leanX*=MOST_LEAN/lean;leanZ*=MOST_LEAN/lean;}
        // The lean grows with height: the foot of a blow is at the blowhole whatever the wind is doing.
        return new double[]{(Math.cos(angle)*radius+leanX*f)*carry,f*blow.height*carry,
                (Math.sin(angle)*radius+leanZ*f)*carry,f};
    }
    /** How big a puff is drawn, in blocks, from the speed it went up at. */
    public static double blowSize(double rise) {return BLOW_SIZE+Math.max(0,rise)*BLOW_SIZE_PER_RISE;}

    // ---------------------------------------------------------------- what each animal throws

    /** Particles in one of each throw, and the steady bids, per tick, of the ones that run for as long as the animal
     *  is doing the thing. */
    public static final double BREACH_OUT=14,BREACH_IN=38,CURTAIN=1.2,PRINT=4;
    public static final double ORCA_BOW=.5,ORCA_WAVE=16;
    public static final double CHIPS=3,SLAP=10,WAKE=.4;
    public static final double SLIDE_FOOT=10;
    public static final double CUT=10;
    public static final double HERON_STRIKE=5;
    /** The most a whale's fluke is watched for after it starts to sound, in ticks; the real end is the tail going under. */
    public static final int FLUKE_TICKS=36;

    /** The cap each effect bids under, per tick: no single animal's throw may take more of the air than this. */
    public static final double WHALE_CAP=60,ORCA_CAP=40,BEAVER_CAP=24,OTTER_CAP=16,REDD_CAP=20,HERON_CAP=12;
    /** How far each is drawn. A whale and an orca are found by their own search, because a blow is meant to be seen
     *  from further than the shared list of nearby things reaches; the others are in that list, which stops at 36. */
    public static final double WHALE_FAR=192,ORCA_FAR=160,ORCA_WAVE_FAR=72,NEAR_FAR=36,REDD_FAR=40;
    /** Ticks between one search for whales and orcas and the next. Their counts are read EVERY tick; only the list of
     *  which animals are there is refreshed on this gate. */
    public static final int SEARCH_EVERY=10;

    /** One emitter, written down so the worst it can do can be read off: particles one animal throws in one go, how
     *  often it can, how many a player has in view at once, and the cap on the effect that throws it. */
    public record Emitter(String name,double burst,double perSecond,int crowd,double cap,String cappedBy) {
        /** One animal, doing it as fast as its own clock lets it. */
        public double oneAnimal() {return burst*perSecond;}
        /** A crowd of them at once, as far as the effect's cap lets that through. */
        public double worst() {return Math.min(oneAnimal()*crowd,cap*20);}
        /** The most one tick can spend, whatever the crowd does. */
        public double worstTick() {return Math.min(burst*crowd,cap);}
    }

    /** Every emitter this lane's animals have. The rates are the animals' own clocks, not guesses: a whale blows
     *  {@code BLOWS} times in {@code UP} ticks, a beaver bites every {@code BITE_EVERY} ticks, a hen beats her bed every
     *  {@code CUT_EVERY}. Each is passed in rather than read, so this class names no game class and can load anywhere. */
    public static List<Emitter> emitters(int whaleUp,int whaleBlows,int breachEvery,int soundCycle,int orcaUp,
                                         int orcaBlows,int washCooldown,int biteEvery,int slapEvery,
                                         int slideTicks,int cutEvery,int strikeEvery) {
        double s=20;
        return List.of(
                new Emitter("whale spout",HUMPBACK.particles(),s/(whaleUp/(double)whaleBlows),3,WHALE_CAP,
                        "BLOWS in UP, and the whale cap"),
                new Emitter("whale breach, leaving",BREACH_OUT,s/breachEvery,2,WHALE_CAP,"BREACH_EVERY, and the whale cap"),
                new Emitter("whale breach, landing",BREACH_IN,s/breachEvery,2,WHALE_CAP,"BREACH_EVERY, and the whale cap"),
                // The curtain is a steady bid while the tail is up, which is at most FLUKE_TICKS once a breath.
                new Emitter("whale fluke curtain",CURTAIN,s,3,WHALE_CAP,"only while the tail is up: FLUKE_TICKS a breath"),
                new Emitter("whale fluke print",PRINT,s/soundCycle,3,WHALE_CAP,"one a breath"),
                new Emitter("orca blow",ORCA.particles(),s/(orcaUp/(double)orcaBlows),6,ORCA_CAP,"BLOWS in UP, and the orca cap"),
                new Emitter("orca bow wave",ORCA_BOW,s,6,ORCA_CAP,"only while running at a floe, and the orca cap"),
                new Emitter("orca wash wave",ORCA_WAVE,s/washCooldown,6,ORCA_CAP,"one wave a run, COOLDOWN between runs"),
                new Emitter("beaver chips",CHIPS,s/biteEvery,5,BEAVER_CAP,"BITE_EVERY, and the beaver cap"),
                new Emitter("beaver slap",SLAP,s/slapEvery,5,BEAVER_CAP,"ALARMED_FOR between slaps"),
                new Emitter("beaver wake",WAKE,s,5,BEAVER_CAP,"only while towing a log, and the beaver cap"),
                new Emitter("river otter slide",SLIDE_FOOT,s/slideTicks,3,OTTER_CAP,"one foot a run, RUN_TICKS a run"),
                new Emitter("redd cut",CUT,s/cutEvery,8,REDD_CAP,"CUT_EVERY, and the redd cap"),
                new Emitter("heron strike",HERON_STRIKE,s/strikeEvery,2,HERON_CAP,"a strike and a look between strikes"));
    }
    /** Particles a second no emitter may exceed with its whole crowd in view, and a tick no one throw may exceed. The
     *  whole atmosphere's own budget is 220 a tick at the full setting; an animal's work is a small share of that. */
    public static final double MOST_PER_SECOND=80,MOST_PER_TICK=60;
}
