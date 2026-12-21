package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;

/** The arithmetic of the live-atmosphere storm sound (phase-2 plan P2-10), with no game types so it can be checked outside
 *  the game: thunder delay, gain and the choice of peal, the gate that lets one roll through per 80 ticks, the rain, roof,
 *  roar, wind and hail-patter gains, the per-tick slew every loop obeys and the gust-onset trigger. {@link StormAudio} and
 *  {@link Thunder} read the atmosphere and play what these laws say. Wind is in metres a second, distances in blocks. */
final class StormAudioLaws {
    /** The speed of sound in blocks a tick: 343 m/s over 20 ticks a second. */
    static final double SOUND_BLOCKS_PER_TICK=17.15;
    /** A flash farther than this is not heard at all. */
    static final double THUNDER_RANGE=12_000;
    /** Under this a peal cracks, under {@link #CLOSE_UNDER} it is a close clap, beyond that it is a low roll. */
    static final double CRACK_UNDER=150,CLOSE_UNDER=800;
    /** At most one roll voice per this many ticks; the loudest pending one wins. */
    static final long ROLL_GAP_TICKS=80;
    /** Underground, indoors or underwater a peal is this fraction as loud, and only the roll is heard. */
    static final double SHELTER_GAIN=.35;
    /** How far toward the flash's bearing a peal is placed. */
    static final double PLACE=16;
    /** The most any loop's gain may change in one tick. */
    static final double SLEW=.02;
    /** The farthest a pending peal may be from now before it is taken for a clock change and dropped, in ticks. */
    static final long MAX_PENDING_TICKS=(long)(THUNDER_RANGE/SOUND_BLOCKS_PER_TICK)+40;
    /** Most pending peals held; the quietest is dropped past this. */
    static final int MAX_PENDING=48;
    private StormAudioLaws() {}

    /** The three thunder sounds. */
    enum Peal {
        CRACK("weather.thunder.crack"),CLOSE("weather.thunder.close"),ROLL("weather.thunder.roll");
        final String sound;
        Peal(String sound){this.sound=sound;}
    }

    static double smoothstep(double a,double b,double x) {
        double t=Math.clamp((x-a)/(b-a),0,1);
        return t*t*(3-2*t);
    }

    // ---- thunder ----

    /** Ticks from a flash to its sound reaching a listener {@code distance} blocks off. */
    static double thunderDelayTicks(double distance) {
        return Math.max(0,distance)/SOUND_BLOCKS_PER_TICK;
    }
    /** {@code (1 - d/12000)^1.5}, 0 at and beyond the range. */
    static double thunderGain(double distance) {
        return Math.pow(Math.clamp(1-Math.max(0,distance)/THUNDER_RANGE,0,1),1.5);
    }
    /** The peal for a flash {@code distance} off. Sheltered listeners (underground, indoors, underwater) hear the roll only. */
    static Peal peal(double distance,boolean sheltered) {
        if(sheltered||distance>=CLOSE_UNDER)return Peal.ROLL;
        return distance<CRACK_UNDER?Peal.CRACK:Peal.CLOSE;
    }
    /** The gain a flash's peal plays at, shelter included. */
    static double pealGain(double distance,boolean sheltered) {
        return thunderGain(distance)*(sheltered?SHELTER_GAIN:1);
    }

    /** A peal waiting for the sound to arrive. {@code ux,uy,uz} is the unit direction of the flash from the listener. */
    record Pending(long due,double gain,Peal peal,double distance,double ux,double uy,double uz) {
        Pending asRoll(double volume) {
            return new Pending(due,volume,Peal.ROLL,distance,ux,uy,uz);
        }
    }

    /** The peals in the air. Everything but a roll plays the tick it is due; rolls pass a gate that lets one through per
     *  {@link #ROLL_GAP_TICKS}, and when it opens the loudest due roll plays and the other due rolls are dropped. */
    static final class ThunderQueue {
        private final List<Pending> pending=new ArrayList<>();
        private final List<Pending> due=new ArrayList<>();
        private long lastRoll=Long.MIN_VALUE/2;

        int size(){return pending.size();}
        void clear(){pending.clear();lastRoll=Long.MIN_VALUE/2;}

        void schedule(Pending p) {
            if(!(p.gain()>0))return;
            pending.add(p);
            if(pending.size()>MAX_PENDING) {
                int quietest=0;
                for(int i=1;i<pending.size();i++) if(pending.get(i).gain()<pending.get(quietest).gain())quietest=i;
                pending.remove(quietest);
            }
        }

        /** What plays at {@code now}, written to {@code out} (cleared first). */
        void poll(long now,boolean sheltered,List<Pending> out) {
            out.clear();
            due.clear();
            for(int i=pending.size()-1;i>=0;i--) {
                Pending p=pending.get(i);
                // A clock that moved under the queue (portal, sleep, rejoin) must not leave a peal stuck for ever.
                if(p.due()-now>MAX_PENDING_TICKS){pending.remove(i);continue;}
                if(p.due()<=now) {
                    pending.remove(i);
                    // A sheltered arrival joins the roll gate. Never replay a late crack
                    // after stepping outside, or attenuate a waiting roll every tick.
                    due.add(sheltered&&p.peal()!=Peal.ROLL?p.asRoll(p.gain()):p);
                }
            }
            Pending roll=null;
            for(Pending p:due) {
                if(p.peal()!=Peal.ROLL){out.add(p);continue;}
                if(roll==null||p.gain()>roll.gain())roll=p;
            }
            if(roll==null)return;
            if(now-lastRoll>=ROLL_GAP_TICKS) {
                lastRoll=now;
                out.add(sheltered?roll.asRoll(pealGain(roll.distance(),true)):roll);
            } else {
                // The gate is shut: due rolls wait for it, the way a second clap waits on the first.
                for(Pending p:due) if(p.peal()==Peal.ROLL)pending.add(p);
            }
        }
    }

    // ---- rain ----

    /** The heavy rain bed under open sky: {@code 0.6 * smoothstep(0.35, 0.9, rain)}. */
    static double rainBedGain(double rain){return .6*smoothstep(.35,.9,rain);}
    /** The roof bed under a roof with rain above: half the open-sky bed. */
    static double roofBedGain(double rain){return .5*rainBedGain(rain);}

    /** The distant roar of a storm outside its core: {@code (1 - clamp01(coreBlocks/3000))^2 * coreIntensity}, silent inside
     *  the core ({@code coreBlocks <= 0}) and faded out as the local rain rises from 0.4 to 0.7. */
    static double roarGain(double coreBlocks,double coreIntensity,double localRain) {
        if(!(coreBlocks>0)||!(coreIntensity>0))return 0;
        double near=1-Math.clamp(coreBlocks/3000,0,1);
        return near*near*Math.clamp(coreIntensity,0,1)*(1-smoothstep(.4,.7,localRain));
    }

    // ---- wind ----

    /** The wind bed: {@code 0.7 * clamp01((|V| + gust - 3)/22)^1.3}. */
    static double windBedGain(double speed,double gust) {
        return .7*Math.pow(Math.clamp((speed+Math.max(0,gust)-3)/22,0,1),1.3);
    }
    /** The wind bed's pitch: {@code 0.8 + 0.4 * clamp01(|V|/30)}. */
    static double windBedPitch(double speed){return .8+.4*Math.clamp(speed/30,0,1);}

    // ---- hail ----

    /** The hail patter loop: {@code 0.8 * clamp01(hailMm/20)} when exposed to the sky. */
    static double hailPatterGain(double hailMm,boolean exposed) {
        return exposed?.8*Math.clamp(hailMm/20,0,1):0;
    }

    // ---- slew ----

    /** One tick of a loop's gain toward {@code target}, at most {@link #SLEW}. */
    static double slew(double current,double target) {
        return current+Math.clamp(target-current,-SLEW,SLEW);
    }

    /** The unit vector {x, z} of a compass bearing (0 north is -z, 90 east is +x). */
    static double[] bearing(double degrees) {
        double r=Math.toRadians(degrees);
        return new double[]{Math.sin(r),-Math.cos(r)};
    }

    // ---- gusts ----

    /** A cell's gust ring felt {@code distanceToCentre} blocks from its centre, 0 to 1: the ring's strength over the
     *  strongest natural ring (22 m/s), a bell of {@code frontWidth} blocks around the ring's radius. This is the "ring
     *  strength at the feet" that {@link GustTrigger} watches. */
    static double ringStrengthAt(double distanceToCentre,double ringRadius,double ringStrength,double frontWidth) {
        if(!(ringStrength>0)||!(frontWidth>0))return 0;
        double u=(distanceToCentre-ringRadius)/frontWidth;
        return Math.clamp(ringStrength/22,0,1)*Math.exp(-.5*u*u);
    }

    /** Decides when a gust onset sounds: the ring strength at the feet rising past {@link #RING_LEVEL} within
     *  {@link #RING_WINDOW} ticks, or the wind rising by {@link #WIND_RISE} m/s within {@link #WIND_WINDOW} ticks, never
     *  twice within {@link #MIN_GAP} ticks. A ring trigger must see the strength fall below {@link #RING_REARM} before it
     *  can fire again, so strength hovering around the level does not chatter. */
    static final class GustTrigger {
        static final int RING_WINDOW=40,WIND_WINDOW=20;
        static final long MIN_GAP=200;
        static final double RING_LEVEL=.3,RING_REARM=.15,WIND_RISE=4;
        private final double[] ring=new double[RING_WINDOW+1],wind=new double[WIND_WINDOW+1];
        private int count;
        private long lastGust=Long.MIN_VALUE/2;
        private boolean armed=true;

        void reset(){count=0;armed=true;lastGust=Long.MIN_VALUE/2;}

        /** One call per tick. Returns the onset's strength 0 to 1, or 0 for none. */
        double update(long tick,double ringStrength,double windSpeed) {
            ring[count%ring.length]=ringStrength;
            wind[count%wind.length]=windSpeed;
            count++;
            if(ringStrength<RING_REARM)armed=true;
            // Only the ticks that exist count: a window not yet filled is as wide as the history so far.
            double ringMin=min(ring,Math.min(count,ring.length));
            double windMin=min(wind,Math.min(count,wind.length));
            double out=0;
            boolean ringFired=false;
            if(armed&&ringStrength>RING_LEVEL&&ringMin<=RING_LEVEL&&count>1) {
                out=Math.clamp(.4+.6*ringStrength,0,1);
                ringFired=true;
            } else if(windSpeed-windMin>=WIND_RISE&&count>1) {
                out=Math.clamp(.4+.6*(windSpeed-windMin)/12,0,1);
            }
            if(out<=0||tick-lastGust<MIN_GAP)return 0;   // a gust the gap holds back may still sound once the gap is over
            lastGust=tick;
            if(ringFired)armed=false;
            return out;
        }

        private static double min(double[] a,int n) {
            double m=Double.POSITIVE_INFINITY;
            for(int i=0;i<n;i++)m=Math.min(m,a[i]);
            return m;
        }
    }
}
