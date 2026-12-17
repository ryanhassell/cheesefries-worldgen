package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R205. A wisp of steam from a sulfur flat's hot ground: pale and faintly yellow, rising slowly from where it was born,
 *  drifting a little, swelling as it thins, and gone within two to four seconds. Vanilla's smoke sprites (generic_7 down
 *  to generic_0) run from a full puff to a speck as it ages, as smoke's do. It is born only at an orifice, a spring's
 *  water or hot crust ({@link SulfurSteam}), so it is always seen leaving the ground, never hanging in open air. */
final class SulfurSteamParticle extends SingleQuadParticle {
    private final FabricSpriteSet sprites;
    private final float full;
    private SulfurSteamParticle(ClientLevel level,double x,double y,double z,double driftX,double rise,double driftZ,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.sprites=sprites;
        setSize(.1F,.1F);
        full=.55F+random.nextFloat()*.3F;
        float shade=.9F+random.nextFloat()*.08F;
        setColor(shade,shade,shade*.9F);
        lifetime=40+random.nextInt(40);
        gravity=0;friction=.94F;hasPhysics=true;
        xd=driftX+(random.nextFloat()-.5F)*.012F;zd=driftZ+(random.nextFloat()-.5F)*.012F;
        yd=rise*(.8+random.nextFloat()*.4);
        quadSize=.12F+random.nextFloat()*.1F;
        setSpriteFromAge(sprites);
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new SulfurSteamParticle(level,x,y,z,dx,dy<=0?.03:dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        super.tick();
        if(!isAlive()) return;
        setSpriteFromAge(sprites);
        float life=(float)age/lifetime;
        // Fades in over the first tenth, thins out over the rest; swells as it rises.
        setAlpha(full*Math.min(1,life*10)*(1-life));
        quadSize*=1.012F;
        yd+=.0012;
    }
}
