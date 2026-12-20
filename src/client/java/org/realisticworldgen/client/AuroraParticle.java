package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;

/** R368. One fold of an aurora: a curtain, not a texture on the sky.
 *
 *  What makes an aurora read as an aurora is that it is a SHEET seen edge-on in places and face-on in others, hanging
 *  vertically and rippling along its length. So a fold is a tall quad that stays upright -- {@code LOOKAT_Y}, which yaws
 *  to face the player but never tips -- and the effect lays a row of them along a line, so a player looking along the row
 *  sees a narrow bright band and one looking across it sees a broad sheet. That is the same thing a real curtain does and
 *  it is the reason a flat billboard never looks right.
 *
 *  The colour is the physics: green from atomic oxygen at about a hundred kilometres, which is most of what is seen, with
 *  the red of oxygen higher up creeping into the top of the fold as it brightens. It pulses slowly along its length, and
 *  it is drawn at its own light because it IS light and the sky behind it is dark.
 *
 *  {@code dy} is how strong the display is; {@code dx} is how far along the curtain this fold sits, which sets its phase
 *  so the whole row ripples together rather than each fold flickering on its own. */
final class AuroraParticle extends SingleQuadParticle {
    private final float full;
    private final double phase;
    private AuroraParticle(ClientLevel level,double x,double y,double z,double along,double strength,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.02F,.02F);
        float power=(float)Math.clamp(strength,0,1);
        full=.10F+.30F*power;
        setAlpha(0);
        quadSize=26F+random.nextFloat()*14F;
        lifetime=140+random.nextInt(120);
        gravity=0;friction=1;hasPhysics=false;
        xd=0;yd=0;zd=0;
        phase=along;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AuroraParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}
    @Override public FacingCameraMode getFacingCameraMode() {return FacingCameraMode.LOOKAT_Y;}
    @Override public int getLightCoords(float partialTick) {return LightCoordsUtil.withBlock(super.getLightCoords(partialTick),15);}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        // The ripple: a wave of brightness travelling along the curtain, which is why the phase carries where the fold
        // stands rather than being drawn per fold.
        // Negative opacity wraps to an opaque flash when Minecraft packs the alpha byte.
        double wave=Math.max(0,.45+.55*Math.sin(age*.055+phase*2.4));
        setAlpha((float)(full*wave*Math.min(1,life*6)*Math.min(1,(1-life)*4)));
        // Oxygen green through the body of it, and the high red creeping into the top as it brightens.
        float red=(float)(.20+.55*wave*wave);
        setColor(red*.6F,1F,.42F+.25F*(float)wave);
    }
}
