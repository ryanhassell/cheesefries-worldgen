package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.tags.FluidTags;

/** R216. A glint of warm water shimmering over a vent's seep: the light bending where warm fluid mixes into cold sea water,
 *  which a diver sees over a mat or at a chimney's lip as a wavering. A pale, tiny speck that wobbles as it rises a block or
 *  two and is gone within a second or two, so the water over the warm ground seems to move. Born only by the vent and mat
 *  blocks' display ticks, only in water, and removed the moment it leaves it. */
final class VentShimmerParticle extends SingleQuadParticle {
    private final FabricSpriteSet sprites;
    private final double phase;
    private VentShimmerParticle(ClientLevel level,double x,double y,double z,double rise,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.sprites=sprites;
        setSize(.02F,.02F);
        float tint=.72F+random.nextFloat()*.2F;
        setColor(tint*.9F,tint,tint);
        lifetime=18+random.nextInt(22);
        gravity=0;friction=.9F;hasPhysics=false;
        yd=rise*(.7+random.nextFloat()*.6);
        quadSize=.05F+random.nextFloat()*.05F;
        phase=random.nextDouble()*Math.PI*2;
        setSpriteFromAge(sprites);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new VentShimmerParticle(level,x,y,z,dy<=0?.015:dy,sprites);
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}
    @Override public void tick() {
        super.tick();
        if(!isAlive()) return;
        if(!inWater(level,x,y,z)) {remove();return;}
        setSpriteFromAge(sprites);
        // The wavering: a sideways sway at a few ticks' period, and a steady lift.
        xd+=Math.cos(age*.7+phase)*.006;zd+=Math.sin(age*.55+phase)*.006;
        yd+=.001;
    }
    static boolean inWater(ClientLevel level,double x,double y,double z) {
        var pos=BlockPos.containing(x,y,z);var fluid=level.getFluidState(pos);
        return fluid.is(FluidTags.WATER)&&y<pos.getY()+fluid.getHeight(level,pos);
    }
}
