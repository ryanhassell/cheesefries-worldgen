package org.realisticworldgen.client;

import org.realisticworldgen.planet.RiverLifeSpeeds;

import java.util.random.RandomGenerator;

/**
 * The pure step of a river leaf (RIVER-LIFE design 3.8). No Minecraft types: {@link RiverLeafParticle} owns the position
 * and the collision move, this class owns the velocity and the state machine, so a test can drive it against a
 * synthetic river.
 *
 * <p>One tick is {@link #step} (decides this tick's velocity from the surroundings), then the caller moves the leaf by
 * that velocity, then {@link #afterMove} (tells the state machine how much of the move was delivered).</p>
 *
 * <p>States: FALL (gravity, sway, wind), FLOAT (held under the water surface, carried by the current; sub-states
 * SNAG, held still against an obstacle, and LODGED, still water where leaves pile up), SINK (a short fade, then gone).</p>
 */
final class LeafDrift {
    private LeafDrift() {}

    enum Mode {FALL, FLOAT, SINK}

    static final double GRAVITY=.0035,TERMINAL=-.035,SWAY=.018,SWAY_RATE=.15,WIND_EASE=.05;
    /** FLOAT: v += (u + W wind - v) K. */
    static final double K=.15,W=.03;
    static final double HOLD_BELOW_SURFACE=.02;
    /** One flowing water level per tick at most, even at a source-to-trickle boundary. */
    private static final double MAX_FLOAT_STEP=1.0/9;
    /** A leaf is still when the current is under this ({@link RiverLifeSpeeds#LEAF_STILL}) and its own speed under {@link #V_STILL}. */
    static final double LEAF_STILL=RiverLifeSpeeds.LEAF_STILL,V_STILL=.006;
    static final int LODGE_TICKS=40,SNAG_MIN=60,SNAG_MAX=400,SNAG_RELEASE_EVERY=20,SINK_TICKS=60;
    static final double SNAG_RELEASE_CURRENT=.02,SNAG_RELEASE_P=.5;
    static final int FALL_LIFE=400,FLOAT_LIFE_MIN=600,FLOAT_LIFE_MAX=1500;
    /** A move that delivered under this share of the requested horizontal displacement snags the leaf. */
    static final double SNAG_SHARE=.5,SNAG_MIN_MOVE=.002;
    static final double SINK_DROP=.004,SINK_DARKEN=.3;

    /** What the world says about the leaf's column this tick: the water surface (NaN when the leaf is not in water) and the current there. */
    record Sample(double surface,double ux,double uz) {
        static final Sample DRY=new Sample(Double.NaN,0,0);
        boolean wet() {return !Double.isNaN(surface);}
    }

    /** Everything the leaf remembers between ticks. Velocity is in blocks per tick. */
    static final class State {
        Mode mode=Mode.FALL;
        double vx,vy,vz;
        /** Raw local wind (b/t) and the fall gain (2.2 + 5.5 gale), fixed at birth. */
        double windX,windZ,fallGain=2.2;
        double phi;
        int age,lifeEnd=FALL_LIFE;
        boolean snagged;int snagHold;
        int stillTicks;boolean lodged;
        int sinkTicks;
        /** 1 fades in on a seeded leaf; the particle sets it, the step only reads {@link #sinkAlpha}. */
        double alpha=1,darken;
        /** True on a seeded leaf until its fade-in has finished. */
        boolean fadeIn;

        /** A leaf born in the air at {@code wind} with the given gain; it starts with the wind's velocity. */
        static State falling(double windX,double windZ,double gale,RandomGenerator rnd) {
            State s=new State();
            s.windX=windX;s.windZ=windZ;s.fallGain=2.2+5.5*gale;
            s.vx=windX*s.fallGain;s.vz=windZ*s.fallGain;s.vy=-.01;
            s.phi=rnd.nextDouble()*Math.PI*2;
            return s;
        }

        /** A leaf born already floating (the unseeded form: full alpha at once). */
        static State floating(double windX,double windZ,RandomGenerator rnd) {
            State s=falling(windX,windZ,0,rnd);
            s.enterFloat(rnd);s.vx=0;s.vz=0;s.vy=0;
            return s;
        }

        /** A leaf the upstream seeder placed on the water: floating, and fading in over {@link #SEED_FADE_TICKS}. */
        static State seeded(double windX,double windZ,RandomGenerator rnd) {
            State s=floating(windX,windZ,rnd);
            s.fadeIn=true;s.alpha=0;
            return s;
        }

        void enterFloat(RandomGenerator rnd) {
            mode=Mode.FLOAT;
            lifeEnd=age+FLOAT_LIFE_MIN+rnd.nextInt(FLOAT_LIFE_MAX-FLOAT_LIFE_MIN+1);
            stillTicks=0;lodged=false;snagged=false;snagHold=0;
        }

        void startSink() {
            if(mode==Mode.SINK)return;
            mode=Mode.SINK;sinkTicks=0;snagged=false;lodged=false;
        }

        double speed() {return Math.hypot(vx,vz);}
        boolean finished() {return mode==Mode.SINK&&sinkTicks>=SINK_TICKS;}
    }

    /**
     * Decides this tick's velocity. In FLOAT, approach the surface from the actual height after collision.
     */
    static void step(State s,double y,Sample w,RandomGenerator rnd) {
        s.age++;
        if(s.mode!=Mode.SINK&&s.age>=s.lifeEnd)s.startSink();
        switch(s.mode) {
            case FALL->fall(s,y,w,rnd);
            case FLOAT->floatStep(s,y,w,rnd,false);
            case SINK->sink(s);
        }
        if(s.fadeIn&&s.mode!=Mode.SINK) {
            s.alpha=Math.min(1,s.age/(double)SEED_FADE_TICKS);
            if(s.age>=SEED_FADE_TICKS)s.fadeIn=false;
        }
    }

    private static void fall(State s,double y,Sample w,RandomGenerator rnd) {
        if(w.wet()&&y<=w.surface()) {
            // The hand-off from air to water: keep the horizontal velocity, then the FLOAT law takes over.
            s.enterFloat(rnd);
            floatStep(s,y,w,rnd,true);
            return;
        }
        double tx=s.windX*s.fallGain,tz=s.windZ*s.fallGain;
        double base=s.vx;// the eased wind part is kept in vx/vz; sway is added per tick and not accumulated
        s.vx=base+(tx-base)*WIND_EASE;
        s.vz=s.vz+(tz-s.vz)*WIND_EASE;
        s.vy=Math.max(s.vy-GRAVITY,TERMINAL);
    }

    /** The sway added to the move of a falling leaf (not stored in the eased velocity). */
    static double swayX(State s) {return s.mode==Mode.FALL?SWAY*Math.sin(s.age*SWAY_RATE+s.phi):0;}

    private static void floatStep(State s,double y,Sample w,RandomGenerator rnd,boolean landing) {
        if(!w.wet()) {
            // The water is gone from under the leaf (it drifted off a bank): it falls again.
            s.mode=Mode.FALL;s.vy=0;s.lodged=false;s.snagged=false;
            s.lifeEnd=Math.min(s.lifeEnd,s.age+FALL_LIFE);
            return;
        }
        double ux=w.ux(),uz=w.uz();
        double u=Math.hypot(ux,uz);
        // Keep an ordinary landing exact. Once afloat, ease the last two levels.
        // Recompute from the delivered position so a blocked move never builds up a later jump.
        double gap=w.surface()-HOLD_BELOW_SURFACE-y;
        double limit=landing?MAX_FLOAT_STEP:Math.min(MAX_FLOAT_STEP,.5*(Math.abs(gap)+HOLD_BELOW_SURFACE));
        s.vy=Math.clamp(gap,-limit,limit);
        if(s.snagged) {
            s.vx=0;s.vz=0;
            if(s.snagHold>0)s.snagHold--;
            else if(s.age%SNAG_RELEASE_EVERY==0&&u>SNAG_RELEASE_CURRENT&&rnd.nextDouble()<SNAG_RELEASE_P)s.snagged=false;
            return;
        }
        if(u>=LEAF_STILL)s.lodged=false;
        if(s.lodged) {
            s.vx=.9*s.vx+.01*s.windX;
            s.vz=.9*s.vz+.01*s.windZ;
            return;
        }
        boolean still=u<LEAF_STILL&&s.speed()<V_STILL;
        s.stillTicks=still?s.stillTicks+1:0;
        if(s.stillTicks>=LODGE_TICKS) {
            s.lodged=true;
            s.vx=.9*s.vx+.01*s.windX;
            s.vz=.9*s.vz+.01*s.windZ;
            return;
        }
        s.vx+=(ux+W*s.windX-s.vx)*K;
        s.vz+=(uz+W*s.windZ-s.vz)*K;
    }

    private static void sink(State s) {
        s.sinkTicks++;
        s.vy=-SINK_DROP;
        s.vx*=.9;s.vz*=.9;
        double f=Math.min(1,s.sinkTicks/(double)SINK_TICKS);
        s.alpha=1-f;s.darken=SINK_DARKEN*f;
    }

    /**
     * Called after the particle moved by (vx, vz) horizontally; {@code delivered} is the horizontal distance it actually
     * travelled. A FLOAT move that delivered under half of the request holds the leaf still against what it hit.
     */
    static void afterMove(State s,double delivered,RandomGenerator rnd) {
        if(s.mode!=Mode.FLOAT||s.snagged)return;
        double requested=s.speed();
        if(requested>SNAG_MIN_MOVE&&delivered<SNAG_SHARE*requested) {
            s.snagged=true;
            s.snagHold=SNAG_MIN+rnd.nextInt(SNAG_MAX-SNAG_MIN+1);
            s.vx=0;s.vz=0;
        }
    }

    /** A falling leaf that reached the ground lies there and fades. */
    static void landed(State s) {if(s.mode==Mode.FALL)s.startSink();}

    // ---------------------------------------------------------------- the upstream seeder (RL-18, design 3.8)

    /** A river column must run faster than this for the seeder to use it. */
    static final double SEED_MIN_CURRENT=.01;
    static final int SEED_COLUMNS=24,SEED_GATE=40,SEED_FADE_TICKS=20;
    static final double SEED_MAX_WANT=.5,SEED_AUTUMN=.4,SEED_GALE=1.0,SEED_MAX_UPSTREAM=32,SEED_UPSTREAM_PER_SPEED=200,SEED_STEP=.5;

    /** A river column as the seeder sees it: where the water surface is and which way and how fast it runs. */
    record Column(double surface,double ux,double uz) {
        double speed() {return Math.hypot(ux,uz);}
    }

    /** What the world answers for a column (x, z), or null when it is not a river column. */
    interface ColumnProbe {Column at(int x,int z);}

    /** Particles per tick the seeder wants: {@code min(.5, .4 autumn canopy + 1.0 gale canopy)}, canopy being the share of surveyed crowns near water. */
    static double seedWant(double autumn,double gale,double canopy) {
        double c=Math.clamp(canopy,0,1);
        double want=SEED_AUTUMN*Math.max(0,autumn)*c+SEED_GALE*Math.max(0,gale)*c;
        return Math.min(SEED_MAX_WANT,want);
    }

    /** How far upstream of a surveyed column a seeded leaf is born: {@code min(32, |u| 200)} blocks. */
    static double seedUpstream(double speed) {return Math.min(SEED_MAX_UPSTREAM,Math.max(0,speed)*SEED_UPSTREAM_PER_SPEED);}

    /**
     * The birth point of a seeded leaf for the surveyed column at (x, z): walks from the column's centre along
     * {@code -u/|u|} for {@link #seedUpstream} blocks in half-block steps and stops at the last point whose column is
     * still a river column (so the leaf never starts on land or on a column the river does not run through). Returns
     * {x, z, surface}, or null when the start column is not a river column.
     */
    static double[] seedPoint(int x,int z,ColumnProbe probe) {
        Column start=probe.at(x,z);
        if(start==null||start.speed()<SEED_MIN_CURRENT)return null;
        double ux=start.ux(),uz=start.uz(),len=start.speed();
        double dx=-ux/len,dz=-uz/len;
        double px=x+.5,pz=z+.5,surface=start.surface();
        double distance=seedUpstream(len);
        for(double walked=SEED_STEP;walked<=distance+1e-9;walked+=SEED_STEP) {
            double nx=x+.5+dx*walked,nz=z+.5+dz*walked;
            Column c=probe.at((int)Math.floor(nx),(int)Math.floor(nz));
            if(c==null)break;
            px=nx;pz=nz;surface=c.surface();
        }
        return new double[]{px,pz,surface};
    }

    /** Whether one more river leaf fits under the soft cap of the particle setting: live count against {@link #softCap}. */
    static boolean roomFor(int live,int settingLevel) {return live<softCap(settingLevel);}

    /** Soft cap on live river leaves for the particle setting: ALL 160, DECREASED 80, MINIMAL 0. */
    static int softCap(int settingLevel) {
        return switch(settingLevel) {case 0->160;case 1->80;default->0;};
    }
}
