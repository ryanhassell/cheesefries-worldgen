package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R222. A drop of the water an eruption throws.
 *
 *  This is WATER, not vapour: it is given the speed it leaves the vent with, it is pulled back down by gravity, and it
 *  lands. That is the whole of the behaviour, and it is what makes a jet read as one — the column stands because drops
 *  are leaving the throat faster than the ones above them are falling, it widens and slows with height because every
 *  drop is decelerating, and when the throat stops feeding it the column collapses from the bottom up on its own,
 *  without anything telling it to. Nothing here is scripted; the shape is the ballistics.
 *
 *  A drop is small, bright and near-white — spray is water broken into droplets, which scatters light rather than
 *  passing it — and darkens a little as it slows near the top of its arc, where the sun is behind it. It dies on contact
 *  with the ground, so the sinter round a vent is where the column ends, and the last tenth of its life fades so a drop
 *  does not wink out. Lifetime is short: a drop that has not landed in three seconds has gone far enough.
 *
 *  Vanilla's own splash and rain sprites are drawn as a streak; this uses the generic puff sprites at a small size, held
 *  at the fullest one instead of ageing through them, because a droplet does not dissipate the way smoke does. */
final class GeyserSprayParticle extends SingleQuadParticle {
    private final float full;
    private GeyserSprayParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.05F,.05F);
        full=.75F+random.nextFloat()*.25F;
        float shade=.90F+random.nextFloat()*.1F;
        setColor(shade,shade,Math.min(1,shade*1.04F));
        // Long enough to rise and fall the length of a plume, and no longer: a drop that is still up after three seconds
        // has left the column and would hang over the basin as a speck.
        lifetime=44+random.nextInt(46);
        // Vanilla scales this by .04 a tick, so 1 is a real falling drop: a drop thrown to reach nine blocks leaves the
        // throat at .85 blocks a tick and is at the top of its arc in about a second, which is what a jet looks like.
        // At a tenth of that it climbed for four and a half seconds and read as a slow fountain.
        gravity=1F;friction=.995F;hasPhysics=true;
        xd=dx;yd=dy;zd=dz;
        quadSize=.055F+random.nextFloat()*.075F;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new GeyserSprayParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        super.tick();
        if(!isAlive()) return;
        float life=(float)age/lifetime;
        setAlpha(full*(life>.9F?(1-life)*10:1));
        // A drop slowing at the top of its arc catches less light than one racing out of the throat.
        if(Math.abs(yd)<.1) quadSize*=.995F;
        // Landed: spray does not lie on the ground.
        if(onGround&&age>2) remove();
    }
}
