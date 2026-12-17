package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;

/** Shared server effects. Each flood owns its eligibility, water depth and damage rules. */
final class FloodEffects {
    private FloodEffects() {}

    static void roar(ServerLevel level,BlockPos at,float volume,float pitch) {
        level.playSound(null,at,SoundEvents.WEATHER_RAIN,SoundSource.WEATHER,volume,pitch);
    }

    static void spray(ServerLevel level,int x,double top,int z,int count,double width) {
        level.sendParticles(ParticleTypes.SPLASH,x+.5,top,z+.5,count,width,.05,width,.1);
    }

    static void foam(ServerLevel level,int x,double top,int z,boolean cloud) {
        level.sendParticles(ParticleTypes.BUBBLE_POP,x+.5,top-.1,z+.5,2,.3,.05,.3,.02);
        if(cloud)level.sendParticles(ParticleTypes.CLOUD,x+.5,top+.2,z+.5,1,.3,.1,.3,.01);
    }

    record Impulse(double x,double y,double z) {}

    static Impulse along(double x,double z,double magnitude,double lift) {
        return new Impulse(x*magnitude,lift,z*magnitude);
    }

    static void carry(LivingEntity living,Impulse push,boolean immersed) {
        living.push(push.x(),push.y(),push.z());
        if(immersed) {
            living.resetFallDistance();
            living.clearFire();
        }
        if(living instanceof ServerPlayer)living.syncVelocity=true;
    }
}
