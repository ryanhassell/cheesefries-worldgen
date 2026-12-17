package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.HashMap;
import java.util.Map;

/** R216. A vent field's voice, and it is a voice heard UNDER water.
 *
 *  WHAT IT IS NOT is half the specification. A surface vent is an airy hiss: a jet of steam into air breaks into small
 *  eddies that radiate high, which is why {@link SulfurSteam}'s fumaroles and a geyser basin sound the way they do. Two
 *  thousand metres down there is no air, no steam and no hiss. The fluid leaving a black smoker is dense and hot, the
 *  water over it weighs on everything, and what reaches a diver is low turbulence, felt as much as heard. So the
 *  authored {@code vent.smoker.jet} has NO jet layer in it at all -- not a filtered one, none -- and the plume's waver
 *  is carried by two rumbles swelling against each other at different rates, which is what a bending plume does. It is
 *  not the geyser's voice with a filter on it, and it could not be made into one.
 *
 *  THREE THINGS, at three ranges. The FIELD rumbles: the ground itself, under everything, wherever a player is inside a
 *  vent field, and it does not waver because rock does not. A SMOKER roars: the nearest live orifice the sweep can find,
 *  louder the closer a player is to it, so a diver can swim up a gradient of sound to a chimney. And a CHIMNEY TICKS:
 *  fresh sulfide cooling and spalling, a one-shot through the same shared gate every other voice in the mod uses.
 *
 *  IT CARRIES FURTHER THAN THE LIGHT DOES, which is the point of it: the field's rumble reaches {@link #FIELD_HEAR}
 *  blocks through water a player can see six blocks through, so a vent field is heard before it is seen, and swum
 *  toward. */
final class VentVoices implements AirEffect {
    /** How far the field's rumble and a smoker's roar carry. Water is dark and sound in it is not. */
    static final int FIELD_HEAR=54,SMOKER_HEAR=38;
    static final int RADIUS=26,PROBES=12,GATE=20;
    static final int TICK_SHORTEST=160,TICK_LONGEST=620;

    private final Map<String,WaterVoice> live=new HashMap<>();
    private int gate;
    private long tick;
    private double[] smoker;

    @Override public String name() {return "vent field";}
    @Override public double want(Air.State s) {return 0;}
    @Override public void emit(Air.State s,double share) {}

    @Override public void voice(Air.State s) {
        boolean inside=s.nearby(WorldgenContent.HYDROTHERMAL_VENTS_BIOME)&&s.underwater;
        if(!inside) {
            live.values().forEach(WaterVoice::release);
            live.entrySet().removeIf(e->{
                var voice=e.getValue();
                if(voice.gone()||voice.stalled(s.time)) {voice.retire();return true;}
                return false;
            });
            smoker=null;
            return;
        }
        if(--gate<=0) {gate=GATE;smoker=orifice(s);}
        // The ground under the field, at the player: it is everywhere in the field and has no one place.
        play(s,"field","vent.field.rumble",s.x,s.y-2,s.z,.55F,1F);
        if(smoker!=null) {
            double distance=s.distance(smoker[0],smoker[1],smoker[2]);
            if(distance<=SMOKER_HEAR) {
                // Louder at the orifice and quieter across the field, which is what lets a diver swim up it.
                float volume=(float)Math.clamp(1.15*Air.fade(distance,4,SMOKER_HEAR),.12,1.15);
                play(s,"smoker","vent.smoker.jet",smoker[0],smoker[1],smoker[2],volume,.94F);
            } else release(s,"smoker");
        } else release(s,"smoker");
        ticks(s);
    }

    private void play(Air.State s,String key,String sound,double x,double y,double z,float volume,float pitch) {
        var voice=live.get(key);
        if(voice==null||voice.gone()||voice.stalled(s.time)) {
            if(voice!=null) voice.retire();
            voice=new WaterVoice(AtmosphereContent.sound(sound).value(),x,y,z,pitch,s.random);
            live.put(key,voice);
            voice.start(s.time);
        }
        voice.want(x,y,z,volume,pitch);
    }
    private void release(Air.State s,String key) {
        var voice=live.get(key);
        if(voice!=null) voice.release();
    }

    /** The nearest live orifice: a sulfide vent with water over it, which is what the field's own decoration lays at a
     *  chimney's mouth. */
    private double[] orifice(Air.State s) {
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),py=s.player.getBlockY(),pz=s.player.getBlockZ();
        double[] best=null;double near=Double.MAX_VALUE;
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS;
            int y=py+random.nextInt(2*RADIUS+1)-RADIUS;
            int z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            var state=s.level.getBlockState(pos.set(x,y,z));
            if(!state.is(WorldgenContent.SULFIDE_VENT)) continue;
            if(!s.level.getFluidState(pos.set(x,y+1,z)).is(FluidTags.WATER)) continue;
            double distance=s.distance(x+.5,y+1.0,z+.5);
            if(distance>=near) continue;
            near=distance;best=new double[]{x+.5,y+1.0,z+.5};
        }
        // A field with no orifice found this sweep keeps the last one: the sweep is a handful of probes and missing is
        // normal, and a roar that blinked out every time it did would be worse than one that lags a second.
        return best!=null?best:smoker;
    }

    /** A chimney spalling. Muffled, close, and gone at once, because water takes the ring off a stone far faster than
     *  air does -- which is baked into the authored sound rather than applied here. */
    private void ticks(Air.State s) {
        if(s.time<tick) return;
        tick=s.time+TICK_SHORTEST+s.random.nextInt(TICK_LONGEST-TICK_SHORTEST);
        double[] at=smoker;
        if(at==null) return;
        if(s.distance(at[0],at[1],at[2])>SMOKER_HEAR*.7) return;
        Air.speak(s,"vent.chimney.tick",at[0]+(s.random.nextDouble()-.5)*4,at[1]+s.random.nextDouble()*3,
                at[2]+(s.random.nextDouble()-.5)*4,.7F,.88F+s.random.nextFloat()*.24F);
    }
}
