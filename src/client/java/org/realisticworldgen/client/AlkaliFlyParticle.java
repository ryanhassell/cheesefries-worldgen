package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.tags.FluidTags;

/** R229. One alkali fly: a dark speck that hangs a hand's breadth over a soda lake's water at the shore, darting a little
 *  about the height it was born at, and gone within a couple of seconds. The sprite is vanilla's single-texel speck,
 *  the one ash uses; the colour is the fly's, near black with a brown cast. It never rises more than half a block from
 *  where it started, because the swarm is a mat on the water's surface, not a cloud in the air, and it is lost the
 *  moment it touches the water. */
final class AlkaliFlyParticle extends SingleQuadParticle {
    private final double home;
    private AlkaliFlyParticle(ClientLevel level,double x,double y,double z,TextureAtlasSprite sprite) {
        super(level,x,y,z,sprite);
        home=y;
        setSize(.02F,.02F);
        // generic_0 is one texel of eight, so the speck is a quarter of this across: .05 to .08 of a block.
        quadSize=.2F+random.nextFloat()*.12F;
        float shade=.05F+random.nextFloat()*.07F;
        setColor(shade*1.1F,shade,shade*.8F);
        lifetime=24+random.nextInt(28);
        gravity=0;friction=.7F;
        xd=(random.nextFloat()-.5F)*.03F;yd=0;zd=(random.nextFloat()-.5F)*.03F;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AlkaliFlyParticle(level,x,y,z,sprites.get(random));
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        // A fly's flight: short darts in any direction, pulled back toward the height it hovers at.
        xd+=(random.nextFloat()-.5F)*.035F;zd+=(random.nextFloat()-.5F)*.035F;
        yd+=(random.nextFloat()-.5F)*.02F+(home-y)*.08;
        move(xd,yd,zd);
        xd*=friction;yd*=friction;zd*=friction;
        if(Math.abs(y-home)>.5) yd=0;
        var pos=BlockPos.containing(x,y,z);var fluid=level.getFluidState(pos);
        if(fluid.is(FluidTags.WATER)&&y<pos.getY()+fluid.getHeight(level,pos)) remove();
    }
}
