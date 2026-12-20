package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R373. Breath steaming in the cold: a small plume that leaves the mouth, swells, slows and is gone.
 *
 *  Warm wet air meeting cold dry air is the whole of it, so the plume is thrown FORWARD at the speed the breath left at
 *  and then almost immediately stops -- a hard friction, not a drift -- while it swells, which is what the eye reads as
 *  a breath rather than as smoke. It lifts a little as it goes, because it is warmer than the air it is in, and it fades
 *  out over its last half so a herd's worth of them never leaves a bank of white standing in the field.
 *
 *  It carries no colour of its own beyond a very slightly blue white: breath is lit by whatever light is on the animal,
 *  so it takes the world's light like any other particle rather than drawing itself bright. How big it is comes from the
 *  speed it was given, which is how the effect says both how cold it is and how hard the thing is working. */
final class AirPuffParticle extends SingleQuadParticle {
    /** Only breath scales freely with speed. A wave can launch spray at several blocks per tick. Capping the
     *  visual input at .06 keeps foam below .8 quad size even at maximum lifetime (36 ticks) and growth. */
    record Appearance(float full, int lifetime, float size, float grow) {
        static Appearance of(boolean foam, double dx, double dy, double dz, int lifeRoll, float sizeRoll, float growthRoll) {
            double force = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (foam) force = Math.min(.06, force);
            return new Appearance((float) Math.clamp(.26 + force * 3.2, .16, .62),
                    16 + lifeRoll + (int) (force * 90),
                    (float) (.055 + force * .85) * (.8F + sizeRoll * .5F),
                    1.028F + growthRoll * .022F);
        }
    }

    private final float full,grow;
    private AirPuffParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,boolean foam,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        float shade=.93F+random.nextFloat()*.06F;
        setColor(shade*.97F,shade*.99F,shade);
        var look=Appearance.of(foam,dx,dy,dz,random.nextInt(16),random.nextFloat(),random.nextFloat());
        full=look.full();
        setAlpha(0);
        lifetime=look.lifetime();
        gravity=0;friction=.80F;hasPhysics=false;
        quadSize=look.size();
        grow=look.grow();
        xd=dx;yd=dy;zd=dz;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AirPuffParticle(level,x,y,z,dx,dy,dz,false,sprites);
    }
    static ParticleProvider<SimpleParticleType> foam(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AirPuffParticle(level,x,y,z,dx,dy,dz,true,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*6)*Math.min(1,(1-life)*2.2F));
        quadSize*=grow;
        // Warm air rises, but only just: a breath that climbs reads as a smoke signal.
        yd+=.0018;
        move(xd,yd,zd);
        xd*=friction;yd*=.92;zd*=friction;
    }
}
