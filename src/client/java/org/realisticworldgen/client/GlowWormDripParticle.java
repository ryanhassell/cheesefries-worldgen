package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.fabric.WorldgenContent;

/** A drop falling from a glow-worm thread: vanilla's water drip in the worms' colour, at full brightness. The drop
 *  hangs, falls, and lies a moment where it lands, and is lost in source water. Vanilla's drip stages are
 *  private classes, so their numbers are copied from DripParticle rather than inherited: a hanging drop keeps 2% of
 *  the fall's gravity and lives 40 ticks, a falling one up to 64/(0.2..1.0) ticks, a landed one up to 16/(0.2..1.0).
 *  It glows the way an obsidian tear does, lighting itself and nothing around it. */
final class GlowWormDripParticle extends SingleQuadParticle {
    enum Stage {HANG,FALL,LAND}
    private final Stage stage;

    private GlowWormDripParticle(ClientLevel level,double x,double y,double z,Stage stage,TextureAtlasSprite sprite) {
        super(level,x,y,z,sprite);
        this.stage=stage;
        setSize(.01F,.01F);
        setColor(0x6a/255F,0x8d/255F,0xff/255F);// the worms' glow, glow_worms_emissive's colour 4: light royal blue
        gravity=stage==Stage.HANG?.06F*.02F:.06F;
        lifetime=switch(stage) {
            case HANG->40;
            case FALL->(int)(64/(random.nextFloat()*.8+.2));
            case LAND->(int)(16/(random.nextFloat()*.8+.2));
        };
    }
    static ParticleProvider<SimpleParticleType> provider(Stage stage,FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new GlowWormDripParticle(level,x,y,z,stage,sprites.get(random));
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),15);}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(lifetime--<=0) {
            remove();
            if(stage==Stage.HANG) level.addParticle(WorldgenContent.GLOW_WORM_DRIP_FALL,x,y,z,xd,yd,zd);
            return;
        }
        yd-=gravity;
        move(xd,yd,zd);
        if(stage==Stage.HANG) {xd*=.02;yd*=.02;zd*=.02;}
        else if(stage==Stage.FALL&&onGround) {
            remove();
            level.addParticle(WorldgenContent.GLOW_WORM_DRIP_LAND,x,y,z,0,0,0);
            return;
        }
        xd*=.98F;yd*=.98F;zd*=.98F;
        var pos=BlockPos.containing(x,y,z);
        var fluid=level.getFluidState(pos);
        if(fluid.isSourceOfType(Fluids.WATER)&&y<pos.getY()+fluid.getHeight(level,pos)) remove();
    }
}
