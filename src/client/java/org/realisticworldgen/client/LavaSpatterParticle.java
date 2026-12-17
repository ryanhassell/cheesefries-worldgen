package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;

/** VO-10. A clot of lava thrown up by a fountain: it leaves the vent fast, climbs, slows, and comes back down under
 *  {@link EruptionShow#LAUNCH_G} while it cools from yellow-white through orange to a dull red and goes out. It is a ballistic
 *  arc, not a drift: the shape of the arc is what makes a curtain of them read as a fountain.
 *
 *  <p>{@code dx,dz} are its horizontal speed and {@code dy} its upward speed in blocks a tick. Its life is the time the arc
 *  takes to come back to the height it left from, so it is out about when it lands. It gives its own light while it is hot and
 *  lights nothing round it. */
final class LavaSpatterParticle extends SingleQuadParticle {
    private final float full;

    private LavaSpatterParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        xd=dx;yd=Math.max(.05,dy);zd=dz;
        gravity=0;friction=1;hasPhysics=false;
        lifetime=(int)Math.clamp(2*yd/EruptionShow.LAUNCH_G*(.85+.3*random.nextDouble()),12,260);
        quadSize=.28F+random.nextFloat()*.42F;
        full=.75F+.2F*random.nextFloat();
        setAlpha(0);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new LavaSpatterParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public int getLightCoords(float partialTick) {
        float cool=1-(float)age/lifetime;
        return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),Math.round(8+7*cool));
    }
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        float cool=1-life;
        // Cooling: yellow-white, orange, then a dull red; it goes out before it lands.
        setColor(1F,.30F+.62F*cool*cool,.06F+.50F*cool*cool*cool);
        setAlpha(full*Math.min(1,life*10)*Math.min(1,cool*4));
        yd-=EruptionShow.LAUNCH_G;
        move(xd,yd,zd);
    }
}
