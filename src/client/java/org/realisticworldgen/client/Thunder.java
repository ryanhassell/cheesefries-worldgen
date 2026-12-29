package org.realisticworldgen.client;

import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.FlashEvent;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.WindowSchedule;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/** R367. Thunder heard after the flash, and the gap between them saying how far off the storm is.
 *
 *  A player who can see a curtain of rain crossing the valley can already tell that weather is coming; what they cannot
 *  tell from looking is HOW FAR, and thunder is the one instrument the world has ever offered for that. Flash, then count,
 *  then the roll: every player alive knows the rule, and a game that flashes and bangs together has thrown away a
 *  measurement it was getting for nothing.
 *
 *  Thunder is the sound of the live atmosphere's own flashes: each {@link FlashEvent} within 12 km is heard after
 *  {@code d / 17.15} ticks at {@code (1 - d/12000)^1.5}, as a crack under 150 blocks, a close clap under 800 and a roll
 *  beyond, with at most one roll per 80 ticks, a third as loud and roll-only under a roof or ground ({@link StormAudioLaws}).
 *  Vanilla's thunder clap is muted in atmosphere levels (P2-9), so the distance-delayed peal of every flash, a real bolt
 *  beside the player included, plays here and nothing is heard twice. Nothing here lights the sky or strikes a bolt: the
 *  flash is drawn, and the real bolt struck, by the lightning lane. A level that is not a planet level has no flashes, so
 *  this effect is silent there and vanilla's thunder is unchanged.
 *
 *  It draws nothing. {@link #want} is zero forever, and every tick of work is in {@link #voice}, which the framework
 *  calls whatever the particle budget did -- because a player who turned particles down did not ask for silence, and
 *  because thunder has never been a particle. */
final class Thunder implements AirEffect {
    private final StormAudioLaws.ThunderQueue queue=new StormAudioLaws.ThunderQueue();
    private final List<StormAudioLaws.Pending> played=new ArrayList<>();
    private final double[] sides=new double[2];
    private long epoch=Long.MIN_VALUE,source;
    private WeakReference<Object> listener;
    // Each advance publishes an immutable batch for its weather interval. Game time can repeat.
    // Keep just the flash records so an inactive voice cannot pin a level or its weather frames.
    private List<FlashEvent> seen=List.of();
    private double lastX,lastZ;

    @Override public String name() {return "thunder";}
    /** Not a particle, ever. */
    @Override public double want(Air.State s) {return 0;}
    @Override public void emit(Air.State s,double share) {}

    @Override public void voice(Air.State s) {
        if(!StormAudio.authority(s.level))return;
        advance(s,AtmosphereView.player());
        if(played.isEmpty())return;
        for(var p:played) {
            // Vanilla's own clap is muted in atmosphere levels (P2-9 LightningThunderMuteMixin), so every due peal,
            // real bolt or not, is played here and nothing doubles.
            double px=s.x+p.ux()*StormAudioLaws.PLACE,py=s.y+p.uy()*StormAudioLaws.PLACE,pz=s.z+p.uz()*StormAudioLaws.PLACE;
            Air.insist(s,p.peal().sound,px,py,pz,(float)Math.min(1,p.gain()),(float)(.74+.26*Math.min(1,p.gain())));
        }
    }

    /** Returns this tick's peals in a reused list. Air reads the new position before the next view is published. */
    List<StormAudioLaws.Pending> advance(Air.State s,AtmosphereNow now) {
        return advance(s,now,s.player);
    }

    List<StormAudioLaws.Pending> advance(Air.State s,AtmosphereNow now,Object player) {
        // A same-level respawn can reuse the entity id and stay inside the jump threshold.
        // Pending bearings and delays were measured at the previous listener.
        boolean replaced=listener!=null&&!listener.refersTo(player);
        if(listener==null||replaced)listener=new WeakReference<>(player);
        boolean reset=replaced||epoch!=s.levelEpoch;
        if(reset||now.ready()&&source!=now.sourceId()) {
            // Air runs before AtmosphereView.tick. On a transfer, respawn or rewind this is still
            // the outgoing view. Startup and a source-only change can take their first batch.
            seen=reset&&epoch!=Long.MIN_VALUE?now.flashes():List.of();
            epoch=s.levelEpoch;
            source=now.sourceId();
            queue.clear();
            sides[0]=sides[1]=0;
        }
        if(now.ready()&&!WeatherSampler.wrapSides(now.frameB()!=null?now.frameB():now.frameA(),sides))
            sides[0]=sides[1]=0;
        // Match the timeline's horizontal jump boundary, including short trips across a wrap.
        double dx=VortexAudioLaws.offset(s.x-lastX,sides[0]),dz=VortexAudioLaws.offset(s.z-lastZ,sides[1]);
        if(!reset&&dx*dx+dz*dz>WindowSchedule.TELEPORT_BLOCKS*WindowSchedule.TELEPORT_BLOCKS) {
            queue.clear();
            // The previous camera's last batch is stale even if the clock stood still.
            seen=now.flashes();
        }
        lastX=s.x;
        lastZ=s.z;
        if(now.ready()&&!seen.equals(now.flashes())) {
            seen=now.flashes();
            for(FlashEvent f:seen) {
                var pending=pending(s.time,VortexAudioLaws.offset(f.x()-s.x,sides[0]),f.y()-s.y,
                        VortexAudioLaws.offset(f.z()-s.z,sides[1]));
                if(pending!=null)queue.schedule(pending);
            }
        }
        // The listener can cross a roof line while the sound is travelling.
        queue.poll(s.time,s.underwater||s.underground||!s.skyOpen,played);
        return played;
    }

    /** One flash {@code (dx,dy,dz)} blocks from the listener at game time {@code time}, as the peal it will be: due after the
     *  speed-of-sound delay, gained by distance, pointing along the flash. Null beyond {@link StormAudioLaws#THUNDER_RANGE}. */
    static StormAudioLaws.Pending pending(long time,double dx,double dy,double dz) {
        double d=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(!(d<=StormAudioLaws.THUNDER_RANGE))return null;
        double inv=d>1e-6?1/d:0;
        double ux=dx*inv,uy=d>1e-6?dy*inv:1,uz=dz*inv;
        long due=time+Math.round(StormAudioLaws.thunderDelayTicks(d));
        return new StormAudioLaws.Pending(due,StormAudioLaws.thunderGain(d),StormAudioLaws.peal(d,false),d,ux,uy,uz);
    }
}
