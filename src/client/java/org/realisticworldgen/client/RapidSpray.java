package org.realisticworldgen.client;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.Heights;
import org.realisticworldgen.fabric.RiverLifeContent;
import org.realisticworldgen.surf.RapidSprayModel;
import org.realisticworldgen.surf.SurfField;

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
    private RapidSprayModel.Plan pending;
    private final RapidSprayModel model=new RapidSprayModel();

    @Override public String name() {return "rapid spray";}
    @Override public double cap() {return RapidSprayModel.CAP;}

    @Override public double want(Air.State s) {
        pending=Surf.emitters(s.level);
        if(pending==null||pending.isEmpty()) return 0;
        var field=Surf.current(s.level);
        if(field==null||Surf.emitters(s.level)!=pending) return 0;
        var live=RapidSprayModel.Live.of(RiverCurrentView.surfaceSampler(field));
        return model.want(pending,s.x,s.y,s.z,deepUnder(s),live,
                (x,y,z)->Air.inSight(s,x,y,z),s.level.getGameTime());
    }

    enum Puff {OFF, FOAM, SPRAY}

    static Puff puff(boolean minimal,boolean enabled,BooleanSupplier ready) {
        if(minimal||!enabled) return Puff.OFF;
        return ready.getAsBoolean()?Puff.SPRAY:Puff.FOAM;
    }

    @Override public void emit(Air.State s,double share) {
        var field=Surf.current(s.level);
        if(field==null||Surf.emitters(s.level)!=pending) return;
        var random=s.random;
        // Spend exactly the existing model slots. Suppressing a puff never buys an extra splash.
        var mode=puff(s.particles==ParticleStatus.MINIMAL,ParticleSettings.enabled(RiverLifeContent.RAPID_SPRAY),
                RapidSprayParticle::available);
        var puff=mode==Puff.SPRAY?RiverLifeContent.RAPID_SPRAY:AtmosphereContent.SEA_FOAM;
        model.emit(share,random::nextDouble,new RapidSprayModel.Sink() {
            @Override public boolean lipCell(int x,int z) {return open(s,field,x,z);}
            @Override public void particle(RapidSprayModel.Kind kind,double x,double y,double z,double dx,double dy,double dz) {
                if(kind==RapidSprayModel.Kind.PUFF&&mode==Puff.OFF) return;
                if(!open(s,field,(int)Math.floor(x),(int)Math.floor(z))) return;
                if(kind==RapidSprayModel.Kind.SPLASH) Air.draw(s,ParticleTypes.SPLASH,x,y,z,dx,dy,dz);
                else Air.draw(s,puff,x,y,z,dx,dy,dz);
            }
        });
    }

    // A same-level unload, freeze or edit can precede the next async survey by several seconds.
    // Only check selected draws. No load, column scan, replacement draw or retained chunk.
    private static boolean open(Air.State s,SurfField field,int x,int z) {
        if(!field.holds(x,z)) return false;
        var chunk=s.level.getChunkSource().getChunk(x>>4,z>>4,ChunkStatus.FULL,false);
        if(chunk==null) return false;
        int top=Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x&15,z&15);
        return matches(field,field.index(x,z),top,chunk.getFluidState(s.scratch.set(x,top,z)).is(FluidTags.WATER));
    }

    static boolean matches(SurfField field,int i,int top,boolean water) {
        // A lip can scatter onto the lower tread or over an open drop. Compare with the
        // surveyed destination, not the upstream particle height.
        if((field.flags[i]&(SurfField.COVERED|SurfField.UNLOADED))!=0||water!=field.water(i)) return false;
        return water?top==Math.floor(field.surface[i]):top+1==field.ground[i];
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
