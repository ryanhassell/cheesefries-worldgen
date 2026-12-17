package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** A broad pixel-edged cloud cell. Overlapping cells make one layered bank rather than a spray of dots. */
final class StormCloudParticle extends SingleQuadParticle {
    private final float full;
    private StormCloudParticle(ClientLevel level,double x,double y,double z,double dx,double height,double dz,FabricSpriteSet sprites){
        super(level,x,y,z,sprites.first());
        int layer=StormCloudAppearance.depthLayer(height);float h=(float)StormCloudAppearance.height(height),strength=(float)StormCloudAppearance.strength(height),shade=StormCloudAppearance.shade(h,layer,strength);
        setColor(shade*.88F,shade*.93F,shade);
        full=StormCloudAppearance.alpha(h,layer,strength);setAlpha(0);
        quadSize=StormCloudAppearance.size(h,layer,strength,random.nextFloat());
        lifetime=90+random.nextInt(55);
        xd=dx*.035;yd=0;zd=dz*.035;
        gravity=0;friction=1;hasPhysics=false;setSize(.02F,.02F);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites){
        return (options,level,x,y,z,dx,dy,dz,random)->new StormCloudParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer(){return Layer.TRANSLUCENT;}
    @Override public void tick(){
        xo=x;yo=y;zo=z;if(age++>=lifetime){remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*7)*Math.min(1,(1-life)*5));
        move(xd,0,zd);
    }
}
