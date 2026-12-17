package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.LightCoordsUtil;

/** R212. One flash of a dinoflagellate in a bioluminescent bay: a pin-point of blue light in the water where something just
 *  disturbed it, gone in under a second.
 *
 *  The sprite is vanilla's own glow, the speck a glow squid sheds, tinted the blue-green of Pyrodinium's light (a peak near
 *  475 nm) with a little spread between flashes; drawn at full brightness the way a glow-worm drop is
 *  ({@link GlowWormDripParticle}), so it lights itself and nothing round it, and the water stays dark. It flashes up in a
 *  couple of ticks and fades by shrinking, since the opaque layer the drop uses is the one that shows through the water's
 *  surface. It drifts a little with the water the mover pushed, slowing fast, and it lives only in water: the moment it is
 *  above the surface or out of the water it is gone, so no light is ever left hanging in the air. */
final class BioluminescenceParticle extends SingleQuadParticle {
    private final float size;
    /** A spark out of the water, from a bottle shaken or broken: it lives in the air, falling a little, and never needs water. */
    private final boolean spark;
    private BioluminescenceParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,TextureAtlasSprite sprite,boolean spark) {
        super(level,x,y,z,sprite);
        this.spark=spark;
        setSize(.02F,.02F);
        size=.07F+random.nextFloat()*.07F;
        quadSize=size*.4F;
        // From deep cyan to a paler blue: the flashes of one swarm are not one colour.
        float t=random.nextFloat();
        setColor(.12F+.22F*t,.62F+.22F*t,1F);
        lifetime=6+random.nextInt(12);
        gravity=0;friction=.82F;hasPhysics=false;
        xd=dx*.25+(random.nextFloat()-.5F)*.01;yd=dy*.1;zd=dz*.25+(random.nextFloat()-.5F)*.01;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new BioluminescenceParticle(level,x,y,z,dx,dy,dz,sprites.get(random),false);
    }
    /** R212. The spark: the same flash, out of the water. */
    static ParticleProvider<SimpleParticleType> spark(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new BioluminescenceParticle(level,x,y,z,dx*4,dy*10,dz*4,sprites.get(random),true);
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),15);}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime||!spark&&!submerged(level,x,y,z)) {remove();return;}
        if(spark) yd-=.004;
        // A flash: up in two ticks, then dimming away.
        float life=(float)age/lifetime;
        quadSize=size*(age<2?.5F+.5F*age:1-life*life);
        move(xd,yd,zd);
        xd*=friction;yd*=friction;zd*=friction;
    }
    /** Whether a point is inside water, under that block's own surface. */
    static boolean submerged(ClientLevel level,double x,double y,double z) {
        var pos=BlockPos.containing(x,y,z);
        var fluid=level.getFluidState(pos);
        return fluid.is(FluidTags.WATER)&&y<pos.getY()+fluid.getHeight(level,pos)-.04;
    }
}
