package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R370 and R371. Air you can see because of what it is doing: steam fog off water, and the shimmer over hot ground.
 *
 *  They are the same particle at two settings because they are the same physics at two temperatures. STEAM FOG is water
 *  the air cannot hold condensing over a river on a cold morning: a broad, slow, near-white sheet that lies ON the water
 *  and is carried sideways by the wind more than it rises. SHIMMER is the air over hot rock rising fast enough to bend
 *  the light through it: a small, almost invisible knot that climbs quickly and is gone.
 *
 *  Both are deliberately at the edge of being seen. Fog that is opaque is a wall; shimmer that is visible is smoke. The
 *  whole of the effect is in dozens of them overlapping, so the alpha of any one is a few hundredths.
 *
 *  {@code dy} is the strength where it was born; {@code dx,dz} are the wind carrying it. */
final class HazeParticle extends SingleQuadParticle {
    private final boolean shimmer;
    private final float full;
    private final double wobble;
    private HazeParticle(ClientLevel level,double x,double y,double z,double dx,double strength,double dz,boolean shimmer,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.shimmer=shimmer;
        setSize(.02F,.02F);
        float power=(float)Math.clamp(strength,0,1);
        if(shimmer) {
            // The air itself, very slightly paler than what is behind it.
            setColor(1F,.98F,.94F);
            full=.030F+.045F*power;
            quadSize=.35F+random.nextFloat()*.45F;
            lifetime=18+random.nextInt(20);
            yd=.055+random.nextDouble()*.05;
        } else {
            float shade=.93F+random.nextFloat()*.06F;
            setColor(shade*.98F,shade*.99F,shade);
            full=.055F+.085F*power;
            quadSize=1.0F+random.nextFloat()*1.8F;
            lifetime=120+random.nextInt(110);
            yd=.0035+random.nextDouble()*.005;
        }
        setAlpha(0);
        gravity=0;friction=1;hasPhysics=false;
        xd=dx;zd=dz;
        wobble=random.nextDouble()*Math.PI*2;
    }
    static ParticleProvider<SimpleParticleType> shimmer(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new HazeParticle(level,x,y,z,dx,dy,dz,true,sprites);
    }
    static ParticleProvider<SimpleParticleType> fog(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new HazeParticle(level,x,y,z,dx,dy,dz,false,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*(shimmer?4:6))*Math.min(1,(1-life)*(shimmer?3:2.2F)));
        quadSize*=shimmer?1.008F:1.0045F;
        // Rising air is not a straight line: it rolls over as it goes, which is what makes a shimmer waver.
        xd+=Math.cos(age*(shimmer?.55:.10)+wobble)*(shimmer?.0035:.00035);
        zd+=Math.sin(age*(shimmer?.47:.08)+wobble)*(shimmer?.0035:.00035);
        move(xd,yd,zd);
        if(shimmer) yd*=.985;
    }
}
