package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;

/** R368. The light of the beam between the motes.
 *
 *  Motes alone read as a swarm of specks. What makes a shaft look like LIGHT is the air between them glowing faintly all
 *  the way down, so a few large, very faint discs are drawn along the same cone, each a second or two long, each so thin
 *  that only their overlap is visible. They never move much: the beam stands still and it is the dust in it that turns.
 *
 *  A haze disc is drawn at a block light of its own, like the motes, because it is light rather than a lit thing. Its
 *  alpha is deliberately at the edge of visibility -- {@link #FAINT} at the strongest a beam ever gets -- since the one
 *  failure this effect cannot survive is looking like fog.
 *
 *  As with the motes, {@code dy} is the beam's strength where the disc was born rather than a velocity. */
final class SunHazeParticle extends SingleQuadParticle {
    /** The most alpha one disc may carry. A shaft is made of dozens of them; any more and it is a cloud. */
    static final float FAINT=.085F;
    private final float full;
    private final int light;
    private SunHazeParticle(ClientLevel level,double x,double y,double z,double dx,double strength,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.01F,.01F);
        float beam=(float)Math.clamp(strength,0,1);
        full=FAINT*(.35F+.65F*beam);
        setColor(1F,.97F,.88F);
        setAlpha(0);
        light=(int)(3+10*beam);
        lifetime=30+random.nextInt(40);
        gravity=0;friction=1;hasPhysics=false;
        quadSize=.9F+random.nextFloat()*1.4F;
        xd=dx*.4;zd=dz*.4;yd=-.002;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new SunHazeParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),light);}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*4)*Math.min(1,(1-life)*2.5F));
        move(xd,yd,zd);
    }
}
