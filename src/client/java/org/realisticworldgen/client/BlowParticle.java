package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R378. One puff of a whale's blow, or of the white a breach throws up.
 *
 *  A blow is a jet that STOPS. Air and spray leave the blowhole fast, the column stands at its full height inside half a
 *  second, and then it hangs and swells and thins, drifting only a little, for two or three seconds -- which is exactly
 *  what lets a player a long way off turn and still see it. So the puff is thrown at the speed {@link AirThrows#puff}
 *  worked out and loses a fifth of it every tick ({@link AirThrows#BLOW_DRAG}), which puts it where the shape wants it
 *  and holds it there; then a slight lift, because the vapour is warm breath in cooler air.
 *
 *  IT IS BIG ON PURPOSE. The spout is the one thing about a whale a player on a boat a hundred and fifty blocks away can
 *  see, and at that range a particle the size of a breath puff is less than a pixel. The top of a humpback's blow is
 *  drawn over a block across and swells toward three, which at that distance is a white knot of a dozen pixels -- and
 *  it is soft and translucent, so close up it is vapour and not a wall.
 *
 *  Its size and life come from how fast it went UP ({@code dy}), never from its sideways speed, so a gale leaning the
 *  column over does not also inflate it. */
final class BlowParticle extends SingleQuadParticle {
    /** The lift a warm puff keeps once the jet has spent itself, blocks a tick per tick. */
    static final double LIFT=.0025;
    private final float full,swell;
    private BlowParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        double rise=Math.max(0,dy);
        float shade=.92F+random.nextFloat()*.07F;
        setColor(shade*.98F,shade*.99F,shade);
        full=.50F+random.nextFloat()*.14F;
        setAlpha(0);
        lifetime=(int)(AirThrows.BLOW_LIFE+rise*AirThrows.BLOW_LIFE_PER_RISE)+random.nextInt(14);
        quadSize=(float)AirThrows.blowSize(rise)*(.85F+random.nextFloat()*.30F);
        swell=1.008F+random.nextFloat()*.008F;
        gravity=0;friction=(float)AirThrows.BLOW_DRAG;hasPhysics=false;
        xd=dx;yd=dy;zd=dz;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new BlowParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        // Up at once -- a blow does not fade in, it bursts -- and out over the last half, so the column thins from
        // the edges and the sky shows through it before it has gone.
        setAlpha(full*Math.min(1,life*9)*Math.min(1,(1-life)*1.9F));
        // It swells most while it is still moving and hardly at all once it hangs.
        quadSize*=life<.4F?swell:1.002F;
        move(xd,yd,zd);
        xd*=friction;zd*=friction;
        yd=yd*friction+LIFT;
    }
}
