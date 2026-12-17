package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;

/** R371. An ember off fresh lava or a cooling obsidian flow: a scrap of glowing crust carried up and going out.
 *
 *  An ember is not a spark and not a flame. It is a solid thing that was hot, so it is thrown up by the air over the
 *  flow, slows, tips over and starts to fall, and COOLS while it does: the colour walks down from white through orange
 *  to a dull red and then to nothing, which is the whole of what makes it read as a cinder rather than as a firefly.
 *  That cooling is also its clock -- it is out before it lands, so no ember ever reaches the ground.
 *
 *  It draws itself lit, since a cinder is its own light source, but it lights nothing round it. */
final class EmberParticle extends SingleQuadParticle {
    private final float full;
    private final double wobble;
    private EmberParticle(ClientLevel level,double x,double y,double z,double dx,double heat,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.01F,.01F);
        float hot=(float)Math.clamp(heat,0,1);
        full=.60F+.35F*hot;
        setAlpha(0);
        quadSize=.035F+.05F*hot+random.nextFloat()*.03F;
        lifetime=30+random.nextInt(50)+(int)(30*hot);
        gravity=0;friction=.985F;hasPhysics=false;
        xd=dx;zd=dz;
        yd=.045+random.nextDouble()*.06*(1+hot);
        wobble=random.nextDouble()*Math.PI*2;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new EmberParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),14);}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        // Cooling: white to orange to dull red, and the light goes out of it before the colour does.
        float cool=1-life;
        setColor(1F,.28F+.62F*cool*cool,.05F+.45F*cool*cool*cool);
        setAlpha(full*Math.min(1,life*8)*cool*cool);
        // Thrown up, slowing, tipping over and starting back down.
        yd-=.0042;
        xd+=Math.cos(age*.28+wobble)*.0022;zd+=Math.sin(age*.24+wobble)*.0022;
        move(xd,yd,zd);
        xd*=friction;zd*=friction;
    }
}
