package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R216. A puff of a black smoker's plume: the sulfide the vent fluid drops the instant it meets cold sea water, rising in a
 *  dense dark column from the orifice, billowing wider and greyer as it climbs and mixes, drifting a little, and thinning out.
 *  Vanilla's smoke sprites (generic_7 down to generic_0) run from a full puff to a speck as it ages, as squid ink's do, and it
 *  is drawn on the opaque layer as vanilla's own underwater particles are, so it thins by its sprite rather than by alpha.
 *  Born only over an orifice ({@link org.realisticworldgen.fabric.SulfideVentBlock}), which sows it through the plume's
 *  height with the height it was born at as {@code dx}, so a puff high in the plume starts already spread and greyed; and it
 *  lives only in water, gone the moment it leaves it. */
final class VentSmokeParticle extends SingleQuadParticle {
    private final FabricSpriteSet sprites;
    private final float grow,shade;
    private VentSmokeParticle(ClientLevel level,double x,double y,double z,double height,double rise,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.sprites=sprites;
        setSize(.1F,.1F);
        float mixed=(float)Math.min(1,height/14);
        shade=.07F+random.nextFloat()*.05F+.16F*mixed;
        setColor(shade,shade*.95F,shade*.9F);
        lifetime=36+random.nextInt(30);
        gravity=0;friction=.93F;hasPhysics=false;
        xd=(random.nextFloat()-.5F)*.02F;zd=(random.nextFloat()-.5F)*.02F;
        yd=rise*(1-.5*mixed);
        quadSize=.22F+random.nextFloat()*.12F+.35F*mixed;
        grow=1.008F+random.nextFloat()*.006F;
        setSpriteFromAge(sprites);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new VentSmokeParticle(level,x,y,z,dx,dy<=0?.06:dy,sprites);
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}
    @Override public void tick() {
        super.tick();
        if(!isAlive()) return;
        if(!VentShimmerParticle.inWater(level,x,y,z)) {remove();return;}
        setSpriteFromAge(sprites);
        float life=(float)age/lifetime;
        // Greys as it mixes, swells as it climbs, and keeps a little buoyancy; the current nudges it sideways.
        float s=shade+.12F*life;
        setColor(s,s*.95F,s*.9F);
        quadSize*=grow;
        yd+=.0015;
        xd+=(random.nextFloat()-.5F)*.004F;zd+=(random.nextFloat()-.5F)*.004F;
    }
}
