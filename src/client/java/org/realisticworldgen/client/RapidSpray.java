package org.realisticworldgen.client;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.FluidTags;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.fabric.RiverLifeContent;
import org.realisticworldgen.surf.RapidSprayModel;

import java.util.function.BooleanSupplier;

/** RL-13. Spray where a river's water breaks: off the rocks it runs into, over the lips of its steps and in the holes
 *  behind its boulders, on EVERY existing rapid in an existing world (client only, no version bump).
 *
 *  Thin on purpose. WHERE is {@link org.realisticworldgen.surf.RapidEmitters}, found in the same {@code SurfField} the
 *  foam mesh and the voice read (built with the field by {@link Surf}, so the spray agrees with the white on the water
 *  and sees a player's edits); HOW MUCH and WHAT is {@link RapidSprayModel}, which is also what the pictures of
 *  {@code tools/RapidPreviewMain} run. This class only hands the model the player's place, the camera's sight and the
 *  field's own speeds and live flow, and draws what the model returns through
 *  {@link Air#draw}, since spray is seen from further than the game keeps a particle.
 *
 *  Waterfalls are {@link WaterfallSpray}'s, and only falls (a river's step is this class's). Only the puffs
 *  use the four-frame spray. The cap is {@link RapidSprayModel#CAP} particles a tick. */
final class RapidSpray implements AirEffect {
    private final RapidSprayModel model=new RapidSprayModel();

    @Override public String name() {return "rapid spray";}
    @Override public double cap() {return RapidSprayModel.CAP;}

    @Override public double want(Air.State s) {
        var plan=Surf.emitters(s.level);
        if(plan==null||plan.isEmpty()) return 0;
        return model.want(plan,s.x,s.y,s.z,deepUnder(s),RapidSprayModel.Live.of((x,z)->RiverFlow.sampleColumn(s.level,x,z)),
                (x,y,z)->Air.inSight(s,x,y,z),s.level.getGameTime());
    }

    enum Puff {OFF, FOAM, SPRAY}

    static Puff puff(boolean minimal,boolean enabled,BooleanSupplier ready) {
        if(minimal||!enabled) return Puff.OFF;
        return ready.getAsBoolean()?Puff.SPRAY:Puff.FOAM;
    }

    @Override public void emit(Air.State s,double share) {
        var random=s.random;
        // Spend exactly the existing model slots. Suppressing a puff never buys an extra splash.
        var mode=puff(s.particles==ParticleStatus.MINIMAL,ParticleSettings.enabled(RiverLifeContent.RAPID_SPRAY),
                RapidSprayParticle::available);
        var puff=mode==Puff.SPRAY?RiverLifeContent.RAPID_SPRAY:AtmosphereContent.SEA_FOAM;
        model.emit(share,random::nextDouble,(kind,x,y,z,dx,dy,dz)->{
            if(kind==RapidSprayModel.Kind.SPLASH) Air.draw(s,ParticleTypes.SPLASH,x,y,z,dx,dy,dz);
            else if(mode!=Puff.OFF) Air.draw(s,puff,x,y,z,dx,dy,dz);
        });
    }

    /** More than {@link RapidSprayModel#DEEPEST_UNDER} blocks of water over the player's eyes. */
    private static boolean deepUnder(Air.State s) {
        if(!s.underwater) return false;
        int x=(int)Math.floor(s.x),z=(int)Math.floor(s.z),y=(int)Math.floor(s.y);
        for(int i=1;i<=RapidSprayModel.DEEPEST_UNDER;i++) {
            if(!s.level.getFluidState(s.scratch.set(x,y+i,z)).is(FluidTags.WATER)) return false;
        }
        return true;
    }
}
