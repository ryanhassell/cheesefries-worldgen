package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.LightCoordsUtil;

/** VO-10. One billow of an eruption's ash column: a big soft grey puff that climbs, swells and is carried off by the wind. A
 *  column is the overlap of dozens of them, so the alpha of any one is low.
 *
 *  <p>{@code dx,dz} are the wind carrying it and {@code dy} is its SIZE in blocks (a billow at the throat of a Plinian column
 *  is 10 blocks across, a Strombolian one 3), which is how the effect says how big the column is without a new argument.
 *
 *  <p>THE LIT BILLOW is the same puff glowing from the vent's heat. At night a column is lit from below: fresh ash and gas
 *  coming out of a lava fountain are incandescent and cool to grey as they climb, so a lit billow is born orange and walks
 *  down to the grey of its sisters over the first half of its life, and gives light only while it is hot. By day the effect
 *  does not ask for any. */
final class AshBillowParticle extends SingleQuadParticle {
    private final boolean lit;
    private final float full;
    private final float shade;
    private final double wobble;

    private AshBillowParticle(ClientLevel level,double x,double y,double z,double dx,double size,double dz,boolean lit,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.lit=lit;
        setSize(.02F,.02F);
        double s=Math.clamp(size,.4,40);
        shade=.26F+random.nextFloat()*.16F;
        setColor(shade*1.04F,shade,shade*.95F);
        full=lit?.26F:(float)(.10+.06*random.nextFloat());
        quadSize=(float)(s*(.8+.4*random.nextFloat()));
        lifetime=90+random.nextInt(70);
        setAlpha(0);
        gravity=0;friction=1;hasPhysics=false;
        xd=dx;zd=dz;
        yd=.05+random.nextDouble()*.05;
        wobble=random.nextDouble()*Math.PI*2;
    }
    static ParticleProvider<SimpleParticleType> cold(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AshBillowParticle(level,x,y,z,dx,dy,dz,false,sprites);
    }
    static ParticleProvider<SimpleParticleType> lit(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new AshBillowParticle(level,x,y,z,dx,dy,dz,true,sprites);
    }
    @Override protected Layer getLayer() {return Layer.TRANSLUCENT;}

    /** How hot a lit billow still is, 1 at birth to 0 at half its life. */
    private float heat() {
        return Math.max(0,1-2F*age/lifetime);
    }

    @Override public int getLightCoords(float partialTick) {
        int base=super.getLightCoords(partialTick);
        return lit?LightCoordsUtil.withBlock(base,Math.round(13*heat())):base;
    }

    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*7)*Math.min(1,(1-life)*2.5F));
        if(lit) {
            float h=heat();
            // Incandescent ash: orange at birth, cooling to the grey the cold billow is.
            setColor(shade+(1F-shade)*h,shade+(.46F-shade)*h,shade+(.12F-shade)*h);
        }
        quadSize*=1.004F;
        xd+=Math.cos(age*.05+wobble)*.0004;
        zd+=Math.sin(age*.04+wobble)*.0004;
        move(xd,yd,zd);
    }
}
