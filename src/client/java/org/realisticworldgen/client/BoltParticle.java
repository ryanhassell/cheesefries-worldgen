package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R375. One segment of the lightning that flickers inside an ash plume.
 *
 *  Volcanic lightning is not weather. It is friction: ash grains grinding against each other in a rising column build a
 *  charge separation the same way ice does in a thunderhead, and the discharge happens INSIDE the cloud, between parts
 *  of it, rather than between cloud and ground. So this never leaves the ash, never strikes anything, sets nothing
 *  alight, and does not light the world -- it is a filament seen through grey, which is what every photograph of it is.
 *
 *  It is also OVER ALMOST AT ONCE. A flash lasts a fraction of a second, and R375 asks for it to be "rare, silent at
 *  distance, and remembered", which is a description of something a player half-catches out of the corner of their eye
 *  and then waits to see again. Eight ticks is that; anything longer reads as a lamp.
 *
 *  It is drawn at its own full block light, because at night it must be the brightest thing in the sky and a filament
 *  lit by the inside of a cloud would not be. The chain of them that makes one bolt is laid by {@link AshFall}, up the
 *  column and off the vertical, so the fork is in the placement rather than in the sprite. */
final class BoltParticle extends SingleQuadParticle {
    /** Ticks a flash stands. Short, because a flash is short. */
    static final int LIFE=8;
    /** Ticks a far client bolt of the atmosphere's flashes stands (P2-9). */
    static final int FAR_LIFE=6;

    /** {@code size} is 0 for the ash plume's flicker (random 1.5 to 3.1 blocks, {@link #LIFE} ticks) and the quad size in
     *  blocks, with {@link #FAR_LIFE} ticks, for one segment of a client bolt from the atmosphere's flashes. */
    private BoltParticle(ClientLevel level,double x,double y,double z,double size,double force,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.01F,.01F);
        // The channel itself is white; what the ash round it does with the light is the faintest blue.
        setColor(.95F,.96F,1F);
        setAlpha(0);
        quadSize=size>0?(float)size*(.85F+random.nextFloat()*.3F):1.5F+random.nextFloat()*1.6F;
        lifetime=size>0?FAR_LIFE:LIFE;
        gravity=0;friction=1;hasPhysics=false;
        xd=0;yd=0;zd=0;
        this.force=(float)Math.clamp(force,0,1);
    }
    private final float force;

    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new BoltParticle(level,x,y,z,Math.max(0,dx),dy,sprites);
    }

    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    /** Lit by itself and not by the cloud it is inside: a discharge in an ash column at midnight is the only light
     *  there is, and one drawn at the ambient light of the inside of a plume would be a grey smudge. */
    @Override public int getLightCoords(float partialTick) {
        return net.minecraft.util.LightCoordsUtil.withBlock(super.getLightCoords(partialTick),15);
    }

    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        // On in one tick and away over the rest, with a stutter in the middle: a discharge is several strokes down one
        // channel, not one steady glow, and the stutter is the whole of why it reads as lightning.
        float life=(float)age/lifetime;
        float stutter=age==2||age==4?.45F:1F;
        setAlpha(force*stutter*(1-life)*(1-life)*.95F);
    }
}
