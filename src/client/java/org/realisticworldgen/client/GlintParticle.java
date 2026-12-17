package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;

/** R368. A crystal catching the light: diamond dust hanging in very cold air, and the halo it makes round the sun.
 *
 *  Diamond dust is not snow. In air cold enough and still enough, water freezes straight out of it as plate and column
 *  crystals that hang almost weightless, and what a player sees is not the crystals but the FLASHES off their faces as
 *  they turn: a glitter with nothing falling in it. So this particle barely moves and barely exists except at the
 *  moments its face comes round -- the alpha spends most of its life near nothing and spikes for two or three ticks at a
 *  time, at a beat of its own, so a field of them twinkles rather than shining.
 *
 *  The same crystals bend the light passing through them by twenty-two degrees, and the ring of them at that angle from
 *  the sun is the halo. Nothing different is needed for it: the same glint, placed on a cone instead of scattered.
 *
 *  It draws itself lit because a flash is light, and it lights nothing. */
final class GlintParticle extends SingleQuadParticle {
    private final float full;
    private final double beat,phase;
    private GlintParticle(ClientLevel level,double x,double y,double z,double dx,double strength,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.01F,.01F);
        float power=(float)Math.clamp(strength,0,1);
        // Ice is colourless, and what comes off it is whatever light is about, with the faintest blue in it.
        float shade=.95F+random.nextFloat()*.05F;
        setColor(shade*.97F,shade*.99F,1F);
        full=.45F+.5F*power;
        setAlpha(0);
        // A crystal is a flash, and a flash is an ANGLE: one at arm's length and one in the halo ninety blocks off are
        // the same size to look at, so the quad is sized from how far away it was born.
        var camera=net.minecraft.client.Minecraft.getInstance().gameRenderer.mainCamera();
        double range=camera.isInitialized()?camera.position().distanceTo(new net.minecraft.world.phys.Vec3(x,y,z)):12;
        quadSize=(float)Math.max(.02,range*(.0035+random.nextDouble()*.0022));
        lifetime=50+random.nextInt(70);
        gravity=0;friction=1;hasPhysics=false;
        xd=dx;zd=dz;yd=-.0012-random.nextDouble()*.0018;
        beat=.35+random.nextDouble()*.5;
        phase=random.nextDouble()*Math.PI*2;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new GlintParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),13);}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        // Dark most of the time and briefly very bright: a face coming round, not a lamp.
        double turn=Math.sin(age*beat+phase);
        float flash=(float)Math.max(0,Math.pow(Math.max(0,turn),9));
        setAlpha(full*flash*Math.min(1,life*8)*Math.min(1,(1-life)*8));
        move(xd,yd,zd);
    }
}
