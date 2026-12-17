package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** VO-9. One mote of the sulfur haze over a fumarole or an acid lake: a soft yellow-white puff that STANDS. The heavy sulfur
 *  gases of a vent do not drift off with the wind the way steam does ({@link SulfurSteamParticle} leaves the orifice and
 *  rises), so a mote is given almost no speed, a slow wobble, and a long life; the haze is the overlap of dozens of them,
 *  and the alpha of any one is a few hundredths.
 *
 *  {@code dy} is the concentration where the mote was born (the gas field's {@code c}, 0.05 to 0.35), and the thicker the
 *  air the stronger the mote, so the edge of the harm is the faintest part of the haze but never invisible. */
final class VolcanicHazeParticle extends SingleQuadParticle {
    private final float full;
    private final double wobble;
    private VolcanicHazeParticle(ClientLevel level,double x,double y,double z,double strength,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        float c=(float)Math.clamp(strength,0,1);
        float shade=.94F+random.nextFloat()*.06F;
        // Pale sulfur: white with the blue taken out.
        setColor(shade,shade*.97F,shade*.66F);
        full=.045F+.22F*c;
        quadSize=1.2F+random.nextFloat()*1.6F;
        lifetime=130+random.nextInt(110);
        setAlpha(0);
        gravity=0;friction=1;hasPhysics=false;
        xd=(random.nextDouble()-.5)*.003;zd=(random.nextDouble()-.5)*.003;
        yd=.001+random.nextDouble()*.003;
        wobble=random.nextDouble()*Math.PI*2;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new VolcanicHazeParticle(level,x,y,z,dy,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*6)*Math.min(1,(1-life)*2.2F));
        quadSize*=1.003F;
        xd+=Math.cos(age*.07+wobble)*.00025;
        zd+=Math.sin(age*.06+wobble)*.00025;
        move(xd,yd,zd);
    }
}
