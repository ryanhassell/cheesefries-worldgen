package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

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

    /** One server pass can visit a body from several players' search boxes. A flood fills
     *  only the space above its bed, even when the search box extends into a cave below. */
    static final class Pass<T> {
        private final Set<T> affected=Collections.newSetFromMap(new IdentityHashMap<>());

        boolean enter(T body,double feet,double head,double bed,double surface) {
            return feet<surface&&head>bed&&affected.add(body);
        }
    }

    static Impulse along(double x,double z,double magnitude,double lift) {
        return new Impulse(x*magnitude,lift,z*magnitude);
    }

    static void carry(LivingEntity living,Impulse push,boolean immersed) {
        // A passenger follows the vehicle. It can still be immersed, but a separate
        // velocity packet would push the rider independently of its mount.
        if(!living.isPassenger()) {
            living.push(push.x(),push.y(),push.z());
            if(living instanceof ServerPlayer)living.syncVelocity=true;
        }
        if(immersed) {
            living.resetFallDistance();
            living.clearFire();
        }
    }
}
