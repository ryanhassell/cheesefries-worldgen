package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.SimpleParticleType;
import org.realisticworldgen.fabric.MercuryContent;
import org.realisticworldgen.fabric.QuicksilverDropFall;

/** A quicksilver drop and the splash where it lands. The drop (stage FALL) is let go by a quicksilver drip block, falls with vanilla's
 *  drip gravity and drag ({@link QuicksilverDropFall}, which a unit test drives), and ends on the first solid face or the surface of
 *  quicksilver it meets going down, where it starts the splash (stage SPLASH, four sprites of two ticks each). It never splashes
 *  in mid air and is gone after 40 ticks at the latest. Vanilla has no such particle: falling dust sinks through a pool and lies on
 *  a ledge, and the water drips are blue. One block wide quad (one texel is a sixteenth of a block, the scale of the block sprites). */
final class QuicksilverDropParticle extends SingleQuadParticle {
    enum Stage {FALL,SPLASH}
    private final Stage stage;
    private final FabricSpriteSet sprites;
    private final QuicksilverDropFall fall;

    private QuicksilverDropParticle(ClientLevel level,double x,double y,double z,Stage stage,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.stage=stage;this.sprites=sprites;
        setSize(.01F,.01F);
        quadSize=.5F;
        gravity=0;
        xd=yd=zd=0;
        fall=stage==Stage.FALL?new QuicksilverDropFall(y):null;
        lifetime=stage==Stage.FALL?QuicksilverDropFall.MAX_AGE+1:8;
    }
    static ParticleProvider<SimpleParticleType> provider(Stage stage,FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new QuicksilverDropParticle(level,x,y,z,stage,sprites);
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}

    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(stage==Stage.SPLASH) {
            if(age++>=lifetime) {remove();return;}
            setSprite(sprites.get(Math.min(age/2,3),3));
            return;
        }
        var result=fall.tick(new LevelWorld());
        age=fall.age();
        y=fall.y();
        switch(result.kind()) {
            case FALLING->setSprite(sprites.get(Math.min(age,4),4));
            case SOLID,POOL->{remove();level.addParticle(MercuryContent.QUICKSILVER_SPLASH,x,result.y(),z,0,0,0);}
            case EXPIRED->remove();
        }
    }

    /** The real level under the drop: the highest collision top and the highest quicksilver surface between two heights. */
    private final class LevelWorld implements QuicksilverDropFall.World {
        @Override public double solidTop(double from,double to) {
            int bx=BlockPos.containing(x,from,z).getX(),bz=BlockPos.containing(x,from,z).getZ();
            for(int by=(int)Math.floor(from);by>=(int)Math.floor(to);by--) {
                var pos=new BlockPos(bx,by,bz);
                var shape=level.getBlockState(pos).getCollisionShape(level,pos);
                if(shape.isEmpty()) continue;
                double top=by+shape.max(Direction.Axis.Y);
                if(top>=to) return Math.min(top,from);
            }
            return Double.NaN;
        }
        @Override public double quicksilverSurface(double from,double to) {
            int bx=BlockPos.containing(x,from,z).getX(),bz=BlockPos.containing(x,from,z).getZ();
            for(int by=(int)Math.floor(from);by>=(int)Math.floor(to);by--) {
                var pos=new BlockPos(bx,by,bz);
                var fluid=level.getFluidState(pos);
                if(!MercuryContent.isQuicksilver(fluid)) continue;
                double surface=by+fluid.getHeight(level,pos);
                if(surface>=to) return Math.min(surface,from);
            }
            return Double.NaN;
        }
    }
}
