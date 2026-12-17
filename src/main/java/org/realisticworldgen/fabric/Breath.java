package org.realisticworldgen.fabric;

public final class Breath {
    private Breath() {}
    /** Concentration below which nothing happens. Mirrors {@code VolcanicGas.HARM}. */
    public static final double THRESHOLD=.05;
    /** Vanilla's drowning damage, per beat. */
    public static final float DAMAGE=2;
    /** Vanilla's empty-bar floor: the supply counts down to this, then the beat lands. */
    public static final int FLOOR=-20;
    /** Design D1, default off: whether Water Breathing and Conduit Power also stop gas, as they stop drowning. */
    public static final boolean EFFECTS_PROTECT=false;
    /** The most ticks a sweep may be apart for the accumulator to carry on; past it the entity is read fresh. */
    public static final int MAX_GAP=8;

    /** Air lost a tick at concentration {@code c}: 0 below the threshold, else {@code .5 + 2.5 c}. */
    public static double loss(double c) {return c<THRESHOLD?0:.5+2.5*Math.min(1,c);}

    /** What one tick does: the supply to set, the accumulator to carry, and whether the empty-bar beat lands now. */
    public record Result(int air,double acc,boolean hurt) {}

    /** One tick of the rule. {@code air} is the supply WE LAST SET (never the one vanilla has just refilled), {@code loss} the
     *  net loss this tick, {@code acc} the fraction carried. */
    public static Result next(int air,double loss,double acc) {
        if(air>0) {
            acc+=loss;
            int whole=(int)Math.floor(acc);
            acc-=whole;
            return new Result(Math.max(0,air-whole),acc,false);
        }
        // The bar is empty: vanilla's beat, nothing of c in it.
        air--;
        if(air<=FLOOR) return new Result(0,0,true);
        return new Result(air,0,false);
    }

    /** Several ticks at once, for a sweep that runs every few ticks: the supply to set and how many beats landed. */
    public record Advance(int air,double acc,int hurts) {}
    public static Advance advance(int air,double loss,double acc,int ticks) {
        int hurts=0;
        for(int i=0;i<ticks;i++) {
            var r=next(air,loss,acc);
            air=r.air();acc=r.acc();
            if(r.hurt()) hurts++;
        }
        return new Advance(air,acc,hurts);
    }

    /** One entity's breath in the gas: what we set last time and the fraction carried, so the supply vanilla refilled in
     *  between is ignored. Dropped when the entity leaves the gas, so the next breath is vanilla's own. */
    public static final class Tracker {
        private int air;private double acc;private long last=Long.MIN_VALUE;
        /** Forgets the entity: its next tick in gas reads the supply it really has. */
        public void reset() {last=Long.MIN_VALUE;}
        /** Runs the rule for the ticks since the last call (one for a per-tick service) and returns the supply to set and
         *  the beats that landed. {@code current} is the supply the entity has now; it is read only when this is the first
         *  tick in the gas or the gap since the last call is too long to trust. */
        public Advance tick(long now,int current,double loss) {
            int gap=(int)Math.min(Integer.MAX_VALUE,now-last);
            if(last==Long.MIN_VALUE||gap<1||gap>MAX_GAP) {air=current;acc=0;gap=1;}
            var a=advance(air,loss,acc,gap);
            air=a.air();acc=a.acc();last=now;
            return a;
        }
    }
}
