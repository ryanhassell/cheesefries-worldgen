package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R377, R430. One bird in a skein, a long way up and going somewhere.
 *
 *  It is a speck, because that is all a migrating goose is at two hundred blocks, and what makes it read as a BIRD
 *  rather than as a piece of grit is its SHAPE and how it moves. R430: it is drawn from four frames of a goose's
 *  silhouette against the sky -- wings up in a V, level, down in a peak, level with the hands swept back -- stepped on
 *  its own beat, where R377 drew one square grain getting bigger and smaller, which at a distance is a dot flickering.
 *  It holds a steady heading and never wavers off it. Its phase comes in with it, so a skein beats in a ragged wave down
 *  its length rather than in unison, and each bird's own rate is a hair different from its neighbour's.
 *
 *  It lives long enough to cross the sky, because a skein that faded out overhead would be a swarm of flies.
 *
 *  {@code dx,dz} are the heading, and {@code dy} carries the beat's phase. */
final class SkeinParticle extends SingleQuadParticle {
    private final float full;
    private final double beat,phase;
    private final FabricSpriteSet sprites;
    private SkeinParticle(ClientLevel level,double x,double y,double z,double dx,double phase,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.get(0,3));
        this.sprites=sprites;
        setSize(.01F,.01F);
        float shade=.10F+random.nextFloat()*.10F;
        setColor(shade*1.05F,shade,shade*.92F);
        full=.85F;
        setAlpha(0);
        // Bigger than the old grain: a silhouette with its wings out is wider than it is tall, and the frames carry
        // empty margin round it.
        quadSize=.9F+random.nextFloat()*.25F;
        lifetime=500+random.nextInt(300);
        gravity=0;friction=1;hasPhysics=false;
        xd=dx;yd=-.0009;zd=dz;
        beat=.30+random.nextDouble()*.08;
        this.phase=phase*7;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new SkeinParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*10)*Math.min(1,(1-life)*10));
        // THE BEAT: a frame a quarter of the stroke -- up, level, down, and level with the hands swept back.
        double cycle=(age*beat+phase)/(Math.PI*2);
        int frame=(int)Math.floor((cycle-Math.floor(cycle))*4)&3;
        setSprite(sprites.get(frame,3));
        move(xd,yd,zd);
    }
}
