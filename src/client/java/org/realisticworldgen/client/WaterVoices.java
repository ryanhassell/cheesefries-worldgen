package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.surf.RapidVoice;
import org.realisticworldgen.surf.SurfField;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** R242, R396 and R379. Moving water gets its own voice, and stops borrowing the geyser's.
 *
 *  THE MECHANISM, because that is what the sound is made from. Falling water is broadband noise, and what tells a player
 *  how big a fall is is not how loud it is but WHICH PART OF THE BAND it is loudest in. A thin chute breaks into small
 *  drops that ring high and die fast, so it is nearly all hiss. A heavy column drags air down with it, and the bubbles
 *  it carries under are big, slow and low, so it is nearly all roar. That is one parameter and it does the work a
 *  library of samples would: {@code water.fall.trickle}, {@code water.fall.rush} and {@code water.fall.roar} are the
 *  same synthesis at three positions along it.
 *
 *  SCALE IS THE POINT, and the measurement already exists. {@link WaterfallSpray} sweeps for plunges and works out each
 *  one's drop, breadth, hearing radius, volume and pitch to throw its spray; those numbers are published as
 *  {@link WaterfallSpray.Voice} and read here unchanged. Nothing is measured twice, so the look and the voice of a fall
 *  can never drift apart: a one-block chute trickles, a five-block fall rushes, a forty-block fall roars and is heard
 *  from thirty blocks off, all off one reading.
 *
 *  WHERE THE PLAYER IS STANDING CHANGES IT, which is the other half of R242. In front of a fall, the scale voice.
 *  BEHIND the curtain -- on the far side of the water from the open face the spray comes off -- the top of the band is
 *  gone, because a sheet of water is between the player and the sound, and what is left is the drumming of the fall on
 *  the rock beside them. UNDER the surface in the plunge pool, the water carries the low end and eats everything else,
 *  and what a diver hears is the bubble cloud going past their ears. Each is a different authored loop, and the voice
 *  fades between them rather than cutting, so swimming in behind a fall is a change a player hears happen.
 *
 *  A FROZEN FALL (R214) is silent, and not by a rule written here: its curtain is ice and its pool is capped, so the
 *  sweep finds no foot, there is no plunge, and there is nothing to give a voice to.
 *
 *  RAPIDS (R396) come off the WHITEWATER FIELD and not off this sweep at all -- see {@link #rapids}, which sums the
 *  rate the river is losing height over the whole reach, because that is what a rapid's noise is made of and because a
 *  rapid is not a step. A riffle whispers, a run works, a boulder rapid roars, and a big one is heard from a hundred
 *  blocks with its hiss already eaten by the air between. SURF (R379) is read from {@link Surf}'s own field, which already knows where the waves are
 *  breaking and how exposed the water is, and a break on rock gets the cliff's voice instead of the beach's.
 *
 *  NOTHING STACKS. At most {@link #VOICES} loops run at once, the nearest and loudest winning, so a gorge with six falls
 *  in it is three voices and not six. Each is a {@link WaterVoice}, which ramps rather than switching, so voices coming
 *  and going as a player walks are never heard to start or stop. */
final class WaterVoices implements AirEffect {
    /** How many continuous water voices may run at once. */
    static final int VOICES=3;
    /** How far a surf voice looks for breaking water, and how many points it probes for it. */
    static final int SURF_REACH=64,SURF_PROBES=48,SURF_GATE=20;
    /** R396, R372. How far out a rapid is listened for, on what stride, and how often. The reach is as far as the field
     *  carries -- a big rapid IS heard from a hundred blocks -- and the stride is why that costs about four thousand
     *  float reads twice a second rather than fifty thousand every frame. The arithmetic itself is {@link RapidVoice}. */
    static final int RAPID_REACH=90,RAPID_STRIDE=3,RAPID_GATE=40;
    /** Ticks between a big fall's gulps. */
    static final int GULP_SHORTEST=140,GULP_LONGEST=520;

    /** One thing making a noise: where it is, which authored loop it uses, and how loud and deep. */
    record Source(String key,String sound,double x,double y,double z,float volume,float pitch,double reach) {
        Source(String key,String sound,double x,double y,double z,float volume,float pitch) {
            this(key,sound,x,y,z,volume,pitch,16);
        }

        /** These loops start at zero, so the channel keeps Minecraft's 16-block falloff even at full volume.
         *  Only compress its last four blocks. Keep the bearing and the slope at 12, reaching silence at reach. */
        Source placed(Air.State s) {
            if(reach<=16) return this;
            double d=s.distance(x,y,z);
            if(d<=12||d>=reach) return this;
            double tail=d-12;
            double scale=(12+tail/(1+tail*(.25-1/(reach-12))))/d;
            return new Source(key,sound,s.x+(x-s.x)*scale,s.y+(y-s.y)*scale,s.z+(z-s.z)*scale,volume,pitch,reach);
        }

        // Confirm a randomly sampled shoreline on the next survey. Ignore brief dips at a fall's edge.
        int switchDelay() {return SURF.equals(key)?SURF_GATE:4;}
    }

    private final Map<String,WaterVoice> live=new HashMap<>();
    private final List<Source> sources=new ArrayList<>();
    private static final String SURF="surf";
    private WeakReference<Object> surfOwner;
    private int surfGate,rapidGate;
    private long gulp;
    private Source surf;
    private Rapid rapid;
    private long rapidEpoch;

    // The survey owns admission, priority and mix. Only the playback point follows the listener.
    record Rapid(RapidVoice reach,Source bid) {
        boolean inRange(Air.State s) {
            double h=reach.hear();
            return s.distanceSqr(reach.x(),reach.y(),reach.z())<h*h;
        }
        Source placed(Air.State s) {
            double[] p=reach.placed(s.x,s.y,s.z);
            return new Source(bid.key,bid.sound,p[0],p[1],p[2],bid.volume,bid.pitch);
        }
    }

    @Override public String name() {return "moving water";}
    @Override public double want(Air.State s) {return 0;}
    @Override public void emit(Air.State s,double share) {}

    // levelEpoch also changes on a clock rewind. Only a new level invalidates the playing loop.
    boolean surfDue(Object level) {
        if(surfOwner==null||!surfOwner.refersTo(level)) {
            surfOwner=new WeakReference<>(level);
            WaterVoice old=live.remove(SURF);
            if(old!=null) Minecraft.getInstance().getSoundManager().stop(old);
        } else if(--surfGate>0) return false;
        surfGate=SURF_GATE;
        return true;
    }

    @Override public void voice(Air.State s) {
        sources.clear();
        falls(s);
        if(surfDue(s.level)) surf=surf(s);
        if(surf!=null&&s.distanceSqr(surf.x,surf.y,surf.z)<SURF_REACH*SURF_REACH) sources.add(surf);
        if(--rapidGate<=0||rapidEpoch!=s.levelEpoch) {
            rapidGate=RAPID_GATE;rapidEpoch=s.levelEpoch;rapid=rapids(s);
        }
        // Drop an old reach on a wrap or a hop beyond hearing. Only a survey can start it again.
        if(rapid!=null&&!rapid.inRange(s)) rapid=null;
        if(rapid!=null) sources.add(rapid.bid);
        // Nearest and loudest first, then only the top few: a valley of falls is a few voices, not a wall of them.
        sources.sort((a,b)->Double.compare(cost(s,b),cost(s,a)));
        int keep=Math.min(VOICES,sources.size());
        // Anything running that is no longer in the keep list is let go, and fades out on its own.
        var wanted=new java.util.HashSet<String>();
        for(int i=0;i<keep;i++) wanted.add(sources.get(i).key);
        live.entrySet().removeIf(e->{
            var voice=e.getValue();
            // A voice the engine never ran is replaced, not kept: it would otherwise sit here silent for ever.
            if(voice.gone()||voice.stalled(s.time)) {voice.retire();return true;}
            if(!wanted.contains(e.getKey())) voice.release();
            return false;
        });
        for(int i=0;i<keep;i++) {
            var source=sources.get(i);
            // At walking speed the six-block proxy can be behind us before the next survey.
            if(rapid!=null&&source==rapid.bid) source=rapid.placed(s);
            else source=source.placed(s);
            var voice=live.get(source.key);
            if(voice==null) {
                voice=new WaterVoice(AtmosphereContent.sound(source.sound).value(),source.x,source.y,source.z,
                        source.pitch,s.random);
                live.put(source.key,voice);
                voice.start(s.time);
            }
            voice.follow(source);
        }
        gulps(s);
    }
    /** How much a source deserves one of the few voices: loud and near beats quiet and far. */
    private double cost(Air.State s,Source source) {
        return source.volume/(1+s.distance(source.x,source.y,source.z)*.08);
    }

    /** The falls and rapids the spray sweep is already holding. */
    private void falls(Air.State s) {
        for(var fall:WaterfallSpray.voices()) {
            double distance=s.distance(fall.x(),fall.y(),fall.z());
            if(distance>=fall.hear()) continue;
            String sound;
            float volume=fall.volume(),pitch=fall.pitch();
            // R396. A RAPID IS NOT A FOOT, and that was the fault this pass closed. The sweep this loop reads finds
            // plunges -- a column of falling water standing on a pool -- and a rapid drawn out of one is a rapid
            // measured by how tall a step is, which is the one thing a rapid is NOT made of. It is measured now where
            // the whitewater is drawn, off the field ({@link #rapids}), so the roar a player hears and the white they
            // see come out of the same numbers and cannot drift apart. A river step is no waterfall foot any more (RL-13), so none reaches here.
            if(inPool(s,fall)) {
                sound="water.fall.under";
                volume*=1.15F;pitch=Math.min(1.1F,pitch*1.05F);
            } else if(behind(s,fall)) {
                sound="water.fall.behind";
                volume*=.9F;
            } else {
                sound=fall.drop()<=2?"water.fall.trickle":fall.drop()<=7?"water.fall.rush":"water.fall.roar";
            }
            sources.add(new Source(key(fall),sound,fall.x(),fall.y(),fall.z(),volume,pitch,fall.hear()));
            // A big fall speaks twice: the water, and the pool taking it. One extra voice, and only for a fall big
            // enough that the pool under it really does boom.
            if(fall.drop()>=10&&fall.width()>=4&&distance<fall.hear()*.7)
                sources.add(new Source(key(fall)+"/pool","water.pool.boom",fall.x(),fall.y(),fall.z(),
                        fall.volume()*.55F,Math.max(.7F,fall.pitch()*.85F),fall.hear()*.7));
        }
    }
    private static String key(WaterfallSpray.Voice fall) {
        return "fall@"+(int)fall.x()+","+(int)fall.y()+","+(int)fall.z();
    }

    /** Whether the player is in the plunge pool under this fall: under the surface, and close to it. */
    private boolean behind(Air.State s,WaterfallSpray.Voice fall) {
        if(fall.airX()==0&&fall.airZ()==0) return false;
        if(s.distance(fall.x(),fall.y(),fall.z())>5) return false;
        // The spray comes off the OPEN face of the plunge, so that is the side a player stands in front of it on. On
        // the other side of the water they are behind the curtain.
        double toX=s.x-fall.x(),toZ=s.z-fall.z();
        return toX*fall.airX()+toZ*fall.airZ()<-.6;
    }
    private boolean inPool(Air.State s,WaterfallSpray.Voice fall) {
        return s.underwater&&s.distance(fall.x(),fall.y(),fall.z())<7;
    }

    /** R396, R372. THE RAPID'S OWN VOICE, and the last thing R396 was missing.
     *
     *  R396's evidence says it plainly: the whitewater was drawn and the SOUND was not there, and it says where to get
     *  it -- "read {@code Surf.field(level,x,z)} and take {@code broken} for how loud, {@code fall} and {@code speed}
     *  for whether it whispers or roars, and {@code slack} for where it does not." What was there instead came off
     *  {@link WaterfallSpray}'s plunge sweep, which finds a STEP in the river and calls a short one a rapid; that
     *  measures a rapid by how far it drops, and a rapid is not a drop. A riffle drops nothing anywhere and is loud
     *  along fifty blocks of bed.
     *
     *  Everything about HOW LOUD, WHICH RAPID and WHICH VOICE is {@link RapidVoice}, which is pure arithmetic over the
     *  field and is what {@code gradlew rapidPreview} measures on R396's study reach, so what is heard here is what was
     *  measured there. This method only asks it, once every {@link #RAPID_GATE} ticks, and places the answer. On still
     *  water every cell fails the first compare and there is no voice at all. */
    private Rapid rapids(Air.State s) {
        var field=Surf.field(s.level,s.x,s.z);
        if(field==null) return null;
        var rapid=RapidVoice.of(field,s.x,s.z,RAPID_REACH,RAPID_STRIDE,
                RapidVoice.LiveScale.ofSpeed(field,(x,z)->RiverFlow.sampleColumn(s.level,x,z)));
        return survey(rapid,s);
    }

    static Rapid survey(RapidVoice rapid,Air.State s) {
        if(rapid==null) return null;
        double distance=s.distance(rapid.x(),rapid.y(),rapid.z());
        String sound=rapid.sound(distance);
        float volume=rapid.volume(distance);
        if(sound==null||volume<=.02F) return null;
        // Voiced from along the line to it rather than at it when it is far: the game's own falloff would otherwise
        // make a rapid more than sixteen blocks off silent, which is exactly the one R396 asks to be heard.
        double[] at=rapid.placed(s.x,s.y,s.z);
        return new Rapid(rapid,new Source("rapid",sound,at[0],at[1],at[2],volume,rapid.pitch(distance)));
    }

    /** The loudest breaking water near the player, read off the surf field the renderer is already keeping. */
    private Source surf(Air.State s) {
        var field=Surf.field(s.level,s.x,s.z);
        if(field==null) return null;
        double bestLoud=0,bx=0,by=0,bz=0;boolean rock=false;
        var random=s.random;
        for(int i=0;i<SURF_PROBES;i++) {
            double angle=i*Math.PI*2/SURF_PROBES;
            double reach=8+random.nextDouble()*(SURF_REACH-8);
            int x=(int)Math.round(s.x+Math.cos(angle)*reach),z=(int)Math.round(s.z+Math.sin(angle)*reach);
            if(!field.holds(x,z)) continue;
            int cell=field.index(x,z);
            if((field.flags[cell]&SurfField.UNLOADED)!=0) continue;
            // Breaking water within a couple of blocks of the waterline is surf; anything further out is just sea.
            if(Math.abs(field.shore[cell])>6) continue;
            double loud=0;
            for(int train=0;train<SurfField.TRAINS;train++) {
                int at=train*field.cells()+cell;
                loud+=field.height[at]*field.breaking[at];
            }
            loud*=.35+.65*field.exposure[cell];
            double y=Float.isNaN(field.surface[cell])?field.ground[cell]:field.surface[cell];
            double distance=s.distance(x+.5,y,z+.5);
            if(!(distance<SURF_REACH)) continue;
            loud/=1+distance*.05;
            if(loud<=bestLoud) continue;
            bestLoud=loud;bx=x+.5;by=y;bz=z+.5;
            // Rock takes a wave dead and throws it back; sand lets it run up. They are not the same noise.
            rock=(field.flags[cell]&SurfField.ROCKY)!=0&&(field.flags[cell]&SurfField.SANDY)==0;
        }
        if(bestLoud<=.02) return null;
        float volume=(float)Math.clamp(bestLoud*1.6,.12,1.1);
        return new Source(SURF,rock?"water.surf.cliff":"water.surf.break",bx,by,bz,volume,
                rock?.92F:1.02F,SURF_REACH);
    }

    /** R242's gulp: the one irregular thing in an otherwise steady roar, and what makes it sound alive. Played through
     *  the same shared gate every other one-shot in the mod goes through, so it can never pile up. */
    private void gulps(Air.State s) {
        if(s.time<gulp) return;
        gulp=s.time+GULP_SHORTEST+s.random.nextInt(GULP_LONGEST-GULP_SHORTEST);
        for(var fall:WaterfallSpray.voices()) {
            if(fall.drop()<6) continue;
            if(s.distance(fall.x(),fall.y(),fall.z())>fall.hear()*.8) continue;
            Air.speak(s,"water.fall.gulp",fall.x(),fall.y(),fall.z(),
                    Math.min(1.2F,fall.volume()*.7F),.86F+s.random.nextFloat()*.2F);
            return;
        }
    }
}
