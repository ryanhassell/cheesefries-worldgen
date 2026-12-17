package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;

/** R371. One flicker of a will-o'-the-wisp: marsh gas burning low over a bog.
 *
 *  A wisp is not a lamp. It is a pale cold flame a hand high that wavers, gutters, goes out and comes back somewhere
 *  else, and everything about this particle is written to make it read as burning rather than as glowing: it leans as it
 *  rises, its size breathes on a fast irregular beat, and it is out within a second. {@link MarshGas} keeps a wisp
 *  standing by spawning a run of these in one place, so what flickers is the flame and what wanders is the fire.
 *
 *  It is drawn at a light of its own, because it is a flame and a bog at night is dark. But it LIGHTS NOTHING: a
 *  particle cannot emit block light, no block is placed and no entity exists, so a wisp shows a player where the wet
 *  ground is and never lets them see by it. That is R371's point exactly -- it leads nowhere, and the bog is telling
 *  them it is there. */
final class WispParticle extends SingleQuadParticle {
    private final float full;
    private final double beat,sway;
    private WispParticle(ClientLevel level,double x,double y,double z,double dx,double heat,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        // Methane burns a pale blue-green; the folklore's "corpse candle" is the greener end of it.
        float green=(float)Math.clamp(heat,0,1);
        setColor(.52F+.20F*green,.92F,.66F+.22F*(1-green));
        full=.30F+.45F*green;
        setAlpha(0);
        lifetime=9+random.nextInt(13);
        gravity=0;friction=.94F;hasPhysics=false;
        quadSize=.13F+.20F*green+random.nextFloat()*.08F;
        beat=1.1+random.nextDouble()*1.4;
        sway=random.nextDouble()*Math.PI*2;
        xd=dx;yd=.008+random.nextDouble()*.012;zd=dz;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new WispParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),12);}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        // The gutter: a fast uneven beat over the whole flame, and out at the end.
        float flicker=(float)(.62+.38*Math.sin(age*beat+sway)*Math.cos(age*beat*.37));
        setAlpha(full*flicker*Math.min(1,life*5)*Math.min(1,(1-life)*2.4F));
        quadSize*=1.012F;
        // A flame leans as it climbs, and the lean wanders.
        xd+=Math.cos(age*.42+sway)*.0016;zd+=Math.sin(age*.35+sway)*.0016;
        move(xd,yd,zd);
        xd*=friction;zd*=friction;
    }
}
