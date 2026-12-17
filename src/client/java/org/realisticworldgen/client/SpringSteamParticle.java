package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R231. A wisp of water vapour off a hot spring: white, slower and taller than R205's sulfur steam, which is a fumarole's
 *  hot gas and carries a yellow cast. This is clean water boiling off a pool, so it is white to faintly blue, rises lazily,
 *  swells a good deal as it thins (a column of steam widens as it cools) and is gone in three to five seconds. Vanilla's
 *  smoke sprites (generic_7 down to generic_0) run from a full puff to a speck as it ages. Born only over a pool's water or
 *  the warm crust round it ({@link SpringSteam}), so it is always seen leaving the water or the ground and never hanging in
 *  open air. */
final class SpringSteamParticle extends SingleQuadParticle {
    private final FabricSpriteSet sprites;
    private final float full;
    private SpringSteamParticle(ClientLevel level,double x,double y,double z,double driftX,double rise,double driftZ,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.sprites=sprites;
        setSize(.1F,.1F);
        full=.5F+random.nextFloat()*.28F;
        float shade=.94F+random.nextFloat()*.06F;
        setColor(shade,shade,1F);
        lifetime=60+random.nextInt(40);
        gravity=0;friction=.96F;hasPhysics=true;
        xd=driftX+(random.nextFloat()-.5F)*.008F;zd=driftZ+(random.nextFloat()-.5F)*.008F;
        yd=rise*(.7+random.nextFloat()*.5);
        quadSize=.14F+random.nextFloat()*.12F;
        setSpriteFromAge(sprites);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new SpringSteamParticle(level,x,y,z,dx,dy<=0?.025:dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        super.tick();
        if(!isAlive()) return;
        setSpriteFromAge(sprites);
        float life=(float)age/lifetime;
        // Fades in over the first eighth, thins out over the rest; swells as it rises and cools.
        setAlpha(full*Math.min(1,life*8)*(1-life));
        quadSize*=1.017F;
        yd+=.0008;
    }
}
