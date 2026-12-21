package org.realisticworldgen.fabric.mob;

import org.realisticworldgen.planet.RiverLifeSpeeds;
import org.realisticworldgen.planet.RiverPushLaw;

/**
 * How a running salmon swims up a river (design 3.10), pure: no Minecraft class is referenced, so the tests and the preview
 * drive the very numbers the goal uses.
 *
 * <p>One tick, in the order of an entity tick (2.4): the push of 3.3.1 with {@code c_eff = k c (1 - .8 L)} (k is
 * {@link #K}, C15), then the thrust {@code A = S (1 - f)} along the heading, then the move (the displacement is recorded),
 * then the drag {@code f}. The push comes from {@link RiverPushLaw#dv}, the same function the entity push calls, so the
 * two can never disagree: the steady displacement is {@code c_eff + S} along the heading, {@code S} being the speed
 * RELATIVE TO THE WATER. Everything here is one-dimensional along the up-river axis; upstream is positive.</p>
 */
public final class SalmonSwim {
    private SalmonSwim() {}

    /** The post-move drag f of a fish ({@code AbstractFish.travel}, 0.9) and the run fish's coupling k (C15). */
    public static final double F=RiverPushLaw.AQUATIC_POST,K=1.0;
    /** Speed relative to the water: cruise and burst (blocks per tick). */
    public static final double CRUISE=.10,BURST=.20;
    /** Vigour per tick: a cruise, a burst, and the pool rest gain of the old goal (a hold in a lee gains twice). */
    public static final double CRUISE_COST=.0016,BURST_COST=.006,REST_GAIN=.0026;
    /** A current faster than this (b/t, the free stream) is too hard to cruise: lee to lee and bursts (3.9). */
    public static final double HARD=RiverLifeSpeeds.FISH_HARD;
    /** How long a fish holds in a lee, in ticks. */
    public static final int HOLD_MIN=20,HOLD_MAX=80;
    /** Leaps (3.10): STEP is a water surface one higher within 2 blocks, ROCK a solid block upstream with its top at most 1 above. */
    public static final double STEP_VY=.42,STEP_FORWARD=.20,STEP_COST=.05,ROCK_VY=.32,ROCK_ODDS=.70,ROCK_COST=.03;
    /** FALL odds (the old LEAP_WORST and LEAP_BEST). */
    public static final double FALL_WORST=.02,FALL_BEST=.20;
    /**
     * The lee share of the lane around a rock in a rock FIELD (the one calibration of this task, 3.10 targets): a lone rock
     * has no lee beside it (flank 0: a fish cannot cross the one exposed cell at c = .22 with a burst of .20), but the lane
     * around a rock in a field runs in the lee of its neighbours' rocks; one third is the lee of the third cell behind a rock.
     * PHYSICS DEBT: not read from blocks anywhere; the goal reads the real lee through RiverLee.
     */
    public static final double FLANK=1.0/3;
    /** Water in the lee of a rock moves {@code 1 - .8 L}; a rock's lee reaches this many cells (the RiverLee scan). */
    public static final int LEE_CELLS=3;

    /** The thrust added to the velocity for a speed {@code s} relative to the water: {@code s (1 - f)}. */
    public static double thrust(double s) {return s*(1-F);}

    /** The effective current of the push, {@code k c (1 - .8 L)}, before the push law's own immersion and strength terms. */
    public static double effective(double c,double lee) {return K*RiverPushLaw.effective(c,1,RiverPushLaw.leeModifier(lee,false));}

    /** The lee share of a cell {@code up} cells (1 to {@link #LEE_CELLS}) behind a solid block: 1, 2/3, 1/3 (0 when none). */
    public static double leeShare(int up) {return up<1||up>LEE_CELLS?0:1-(up-1)/(double)LEE_CELLS;}

    /** What one tick did: the velocity left after the drag, and the displacement of the move (upstream positive). */
    public record Move(double velocity,double displacement) {}

    /**
     * One tick along the up-river axis. {@code v} is the velocity (upstream positive), {@code cDown} the effective current
     * pushing the fish DOWNSTREAM (&gt;= 0), {@code s} the speed relative to the water the fish swims at (&gt;= 0).
     */
    public static Move tick(double v,double cDown,double s) {
        double dv=RiverPushLaw.dv(-cDown,v,1.0,F,0,1.0);
        double d=v+dv+thrust(s);
        return new Move(F*d,d);
    }

    /** Net upstream displacement per tick once settled: {@code s - c_eff}. */
    public static double steady(double cDown,double s) {return s-cDown;}

    /** Mean upstream displacement per tick of a fish swimming at a fixed {@code s} in a fixed current for {@code ticks}. */
    public static double fixedRun(double cDown,double s,int ticks) {
        double v=0,x=0;
        for(int t=0;t<ticks;t++) {Move m=tick(v,cDown,s);x+=m.displacement();v=m.velocity();}
        return x/ticks;
    }

    /** Odds of a FALL leap at a vigour (0 to 1): most fail. */
    public static double fallOdds(double vigour) {return FALL_WORST+(FALL_BEST-FALL_WORST)*clamp01(vigour);}
    /** Odds of a STEP leap: {@code .10 + .55 vigour}. */
    public static double stepOdds(double vigour) {return .10+.55*clamp01(vigour);}

    // ------------------------------------------------------------------ the policy: what a fish does with the current it feels

    public enum Gait {
        /** Free stream at or under {@link #HARD}: swim at {@link #CRUISE}. */
        CRUISE,
        /** Burst to the next lee. */
        BURST,
        /** Sitting in a lee, matching the water, resting. */
        HOLD,
        /** A burst failed or vigour ran out: drift, and grab the first lee. */
        SEEK
    }

    /**
     * The fish's decision each tick, pure. The free stream {@code c} picks the mode: at or under {@link #HARD} the fish cruises;
     * over it, it goes lee to lee: a burst until it is in a lee (the share {@code lee} at least .9), a hold of 20 to 80 ticks
     * that gains {@code 2 REST_GAIN} a tick, and the next burst. A burst that stops making ground (three ticks with no upstream
     * displacement) or runs the vigour under {@link #FLOOR} turns into a SEEK: match the current up to cruise speed until a lee or a pool rest.
     */
    public static final class Brain {
        public static final double FLOOR=.12;
        private Gait gait=Gait.CRUISE;
        private double vigour=1;
        private int holdLeft,still;
        private boolean left;

        public Brain() {}
        public Brain(double vigour) {this.vigour=clamp01(vigour);}

        public Gait gait() {return gait;}
        public double vigour() {return vigour;}
        public void vigour(double v) {vigour=clamp01(v);}
        /** A full pool rest can finish without the fish ever finding a lee. Let the next
         *  push choose its gait again if the recovered fish can outswim this current. */
        void resumeAfterRest(double cEff) {
            if(gait==Gait.SEEK&&vigour>FLOOR&&cEff<BURST) gait=Gait.CRUISE;
        }

        /** Takes {@code cost} vigour (a leap), never under 0. */
        public void spend(double cost) {vigour=clamp01(vigour-cost);}

        /**
         * One tick of the decision. {@code c} is the free stream, {@code cEff} the effective current here, {@code lee} the lee
         * share here, {@code lastDisplacement} what the previous tick moved upstream. Returns the speed relative to the water.
         */
        public double step(double c,double cEff,double lee,double lastDisplacement) {
            boolean inLee=lee>=.9;
            if(c<=HARD) {
                if(gait!=Gait.CRUISE) {gait=Gait.CRUISE;holdLeft=0;still=0;}
                if(vigour<=0)return station(cEff,lastDisplacement);
                vigour=clamp01(vigour-CRUISE_COST);
                return CRUISE;
            }
            if(gait==Gait.CRUISE) {
                gait=inLee?Gait.HOLD:Gait.BURST;
                if(inLee)holdLeft=holdTicks();
                left=false;still=0;
            }
            if(gait==Gait.HOLD) {
                vigour=clamp01(vigour+2*REST_GAIN);
                if(--holdLeft>0)return station(cEff,lastDisplacement);
                gait=Gait.BURST;left=false;still=0;
            }
            if(gait==Gait.SEEK) {
                if(inLee) {gait=Gait.HOLD;holdLeft=holdTicks();return station(cEff,lastDisplacement);}
                return seek(cEff);
            }
            // BURST
            if(!inLee)left=true;
            else if(left&&vigour>0) {gait=Gait.HOLD;holdLeft=holdTicks();return station(cEff,lastDisplacement);}
            still=lastDisplacement<=0?still+1:0;
            if(vigour<=FLOOR||still>=3) {gait=Gait.SEEK;still=0;return inLee?station(cEff,lastDisplacement):seek(cEff);}
            vigour=clamp01(vigour-BURST_COST);
            return BURST;
        }

        /** A tired fish in water with no lee swims as hard as a cruise allows against the current (it pays the cruise cost for it): it holds ground in slow water and washes back only in fast. */
        private double seek(double cEff) {
            if(vigour<=0)return 0;
            double s=Math.max(0,Math.min(CRUISE,cEff));
            vigour=clamp01(vigour-CRUISE_COST*s/CRUISE);
            return s;
        }

        private int holdTicks() {return HOLD_MIN+(int)Math.round((HOLD_MAX-HOLD_MIN)*(1-vigour));}

        /**
         * Holding station: swim as fast as the water pushes back AND brake the drift, so the next displacement is zero
         * (never more than a burst, never backwards). The thrust {@code s - c_eff = -9 lastDisplacement} is what cancels
         * the velocity {@code f lastDisplacement} carried over, which costs nothing here: a lee is where a fish rests.
         */
        private static double station(double cEff,double lastDisplacement) {
            return Math.max(0,Math.min(BURST,cEff-F/(1-F)*lastDisplacement));
        }
    }

    // ------------------------------------------------------------------ a one-dimensional river for the tests and the preview

    /**
     * A lane: free stream {@code c}, a rock every {@code spacing} cells (0 = open water), and the lee share {@code flank} of the
     * cell beside a rock (the lane around it). Cells count downstream from 0; the fish's coordinate x is upstream-positive, so
     * its cell is {@code floor(-x)}.
     */
    public record Lane(double c,int spacing,double flank,int shift) {
        public Lane(double c,int spacing,double flank) {this(c,spacing,flank,0);}
        public static Lane open(double c) {return new Lane(c,0,0);}
        public boolean rock(int cell) {return spacing>0&&Math.floorMod(cell-shift,spacing)==0;}
        public double lee(double x) {
            int cell=(int)Math.floor(-x);
            if(rock(cell))return flank;
            for(int i=1;i<=LEE_CELLS;i++)if(rock(cell-i))return leeShare(i);
            return 0;
        }
        public double cEff(double x) {return effective(c,lee(x));}
    }

    /** What a run of the policy did. */
    public record Run(double meanUp,double end,double vigour,int holds) {}

    /** The policy over a lane from {@code x0} for {@code ticks}; the mean upstream displacement is {@code (end - x0) / ticks}. */
    public static Run run(Lane lane,Brain brain,double x0,int ticks) {return run(lane,brain,x0,ticks,null,null);}

    /** The same, recording the position (and the gait ordinal) before each tick into the arrays when they are not null. */
    public static Run run(Lane lane,Brain brain,double x0,int ticks,double[] xs,byte[] gaits) {
        double x=x0,v=0,last=0;int holds=0;
        Gait before=brain.gait();
        for(int t=0;t<ticks;t++) {
            if(xs!=null)xs[t]=x;
            if(gaits!=null)gaits[t]=(byte)brain.gait().ordinal();
            double cEff=lane.cEff(x);
            double s=brain.step(lane.c(),cEff,lane.lee(x),last);
            if(brain.gait()==Gait.HOLD&&before!=Gait.HOLD)holds++;
            before=brain.gait();
            Move m=tick(v,cEff,s);
            x+=m.displacement();v=m.velocity();last=m.displacement();
        }
        return new Run((x-x0)/ticks,x,brain.vigour(),holds);
    }

    private static double clamp01(double v) {return v<0?0:Math.min(1,v);}
}
