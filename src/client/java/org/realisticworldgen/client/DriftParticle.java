package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R369. Something light enough to be carried: a grain of pollen, or a seed's fluff.
 *
 *  Both are the same problem -- a thing whose weight is so small against the air that it never really falls, it only
 *  sinks -- and they differ in how much air they catch. POLLEN is a speck: it sinks slowly, hardly turns, and goes with
 *  the wind almost exactly. FLUFF is a parachute: it sinks slower still, wanders off the wind as it goes, and lifts
 *  again on the least eddy, which is why a meadow of thistledown in July looks like it is going up rather than down.
 *
 *  Neither has any physics against blocks; a seed that bounced off a fence post would cost more than the whole effect is
 *  worth. Both fade in and out so nothing appears in front of a player, and both live long enough -- fifteen to
 *  twenty-five seconds for fluff -- to actually cross a clearing, which is the only way the wind carrying them is
 *  visible at all.
 *
 *  {@code dx,dz} are the wind where it was born; {@code dy} is how strong the drift is, which the effect uses to say how
 *  near the source it is. */
final class DriftParticle extends SingleQuadParticle {
    private final boolean fluff;
    private final float full;
    private final double sway,rate;
    private DriftParticle(ClientLevel level,double x,double y,double z,double dx,double strength,double dz,boolean fluff,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.fluff=fluff;
        setSize(.01F,.01F);
        float near=(float)Math.clamp(strength,0,1);
        if(fluff) {
            // Thistledown and cotton grass: white, and bigger than it has any business being.
            float shade=.92F+random.nextFloat()*.07F;
            setColor(shade,shade,shade*.97F);
            full=.45F+.35F*near;
            quadSize=.055F+random.nextFloat()*.055F;
            lifetime=300+random.nextInt(220);
            yd=-.0016-random.nextDouble()*.0016;
        } else {
            // Pollen: the yellow-green of a pine wood in May, and barely a speck.
            float warm=.78F+random.nextFloat()*.2F;
            setColor(warm,warm*.92F,.28F+random.nextFloat()*.2F);
            full=.35F+.4F*near;
            quadSize=.018F+random.nextFloat()*.020F;
            lifetime=160+random.nextInt(160);
            yd=-.0032-random.nextDouble()*.0028;
        }
        setAlpha(0);
        gravity=0;friction=1;hasPhysics=false;
        xd=dx;zd=dz;
        sway=random.nextDouble()*Math.PI*2;
        rate=(fluff?.055:.03)+random.nextDouble()*.04;
    }
    static ParticleProvider<SimpleParticleType> pollen(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new DriftParticle(level,x,y,z,dx,dy,dz,false,sprites);
    }
    static ParticleProvider<SimpleParticleType> fluff(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new DriftParticle(level,x,y,z,dx,dy,dz,true,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*12)*Math.min(1,(1-life)*4));
        // The wander: a parachute catches the air sideways and lifts on an eddy; a speck barely does.
        double catchAir=fluff?1:.25;
        xd+=Math.cos(age*rate+sway)*.00055*catchAir;
        zd+=Math.sin(age*rate*.83+sway)*.00055*catchAir;
        if(fluff) yd+=Math.sin(age*rate*.6+sway)*.00035;
        move(xd,yd,zd);
    }
}
