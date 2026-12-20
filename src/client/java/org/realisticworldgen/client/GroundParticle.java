package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;

/** R373. What a footfall throws up, coloured by what it landed on.
 *
 *  There are two of these and they are the same class because they differ only in weight. A PUFF is the cloud -- dust off
 *  dry dirt, spatter off mud, powder off deep snow -- which hangs, spreads low and settles; a GRAIN is the solid part --
 *  sand thrown forward by a boot, grit sliding down a scree apron, snow off a dune's lee face -- which falls, bounces off
 *  the ground and stops.
 *
 *  Neither carries a colour in its sprite. Instead each reads the one block under where it was born and takes that
 *  block's own map colour, so the same two particles are pale in quartz sand, red in red sand, near black in mud, white
 *  in snow and grey on a gravel bar, and any block any other lane adds later is coloured correctly the day it is laid
 *  without a line being written here. One block read at birth, and nothing after. */
final class GroundParticle extends SingleQuadParticle {
    /** How far down a particle looks for the ground whose colour it takes. */
    static final int GROUND_SEARCH=26;
    /** A puff reaches full opacity at .15. Keep its size and lifetime at that scale too,
     *  even when a fast gust or a devil's tangent launches it much faster. */
    record Puff(float full, int lifetime, float size) {
        static final float GROW = 1.021F;

        static Puff of(double dx, double dy, double dz, int lifeRoll, float sizeRoll) {
            double force = Math.min(.15, Math.sqrt(dx * dx + dy * dy + dz * dz));
            return new Puff((float) Math.clamp(.30 + force * 2.4, .18, .66),
                    14 + lifeRoll + (int) (force * 40),
                    (float) (.09 + force * 1.1) * (.7F + sizeRoll * .7F));
        }
    }

    enum Kind { GRAIN, PUFF, FRAGMENT }
    private final boolean grain;
    private final float full;
    private GroundParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,Kind kind,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        grain=kind!=Kind.PUFF;
        setSize(grain?.02F:.04F,grain?.02F:.04F);
        // Otter shell and bear comb share one option. Neither originates in the ground below.
        if(kind==Kind.FRAGMENT) setColor(.90F,.82F,.64F);
        else tint(level,x,y,z);
        if(grain) {
            full=.95F;
            lifetime=10+random.nextInt(18);
            quadSize=.06F+random.nextFloat()*.07F;
            gravity=1.1F;friction=.92F;hasPhysics=true;
        } else {
            var puff=Puff.of(dx,dy,dz,random.nextInt(18),random.nextFloat());
            full=puff.full();
            lifetime=puff.lifetime();
            quadSize=puff.size();
            gravity=.012F;friction=.86F;hasPhysics=false;
        }
        setAlpha(0);
        xd=dx;yd=dy;zd=dz;
    }
    /** The colour of the ground this came off: the block under the spawn point, or the one it stands in. */
    private void tint(ClientLevel level,double x,double y,double z) {
        var pos=BlockPos.containing(x,y-.2,z).mutable();
        var state=level.getBlockState(pos);
        // A footfall's dust is born a finger over the ground, but a dust devil's is born twenty blocks up it, so the
        // ground is looked for DOWNWARD rather than assumed to be one block below. A column with nothing under it at all
        // keeps the map colour of air, which is black, so it falls back to a neutral dust instead.
        for(int down=0;down<GROUND_SEARCH&&state.isAir();down++) state=level.getBlockState(pos.move(0,-1,0));
        int colour=state.isAir()?0xA89880:state.getMapColor(level,pos).col;
        if(colour==0) colour=0xA89880;
        // Lifted off the block's own colour, because airborne dust is lit from every side and always reads lighter than
        // the ground it came from; a puff in the true colour of mud is a hole in the world.
        float r=(colour>>16&255)/255F,g=(colour>>8&255)/255F,b=(colour&255)/255F;
        float lift=grain?.12F:.26F;
        setColor(r+(1-r)*lift,g+(1-g)*lift,b+(1-b)*lift);
    }
    static ParticleProvider<SimpleParticleType> puff(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new GroundParticle(level,x,y,z,dx,dy,dz,Kind.PUFF,sprites);
    }
    static ParticleProvider<SimpleParticleType> grain(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new GroundParticle(level,x,y,z,dx,dy,dz,Kind.GRAIN,sprites);
    }
    static ParticleProvider<SimpleParticleType> fragment(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new GroundParticle(level,x,y,z,dx,dy,dz,Kind.FRAGMENT,sprites);
    }
    @Override protected Layer getLayer() {return grain?Layer.OPAQUE:Layer.TRANSLUCENT;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*(grain?8:5))*Math.min(1,(1-life)*(grain?4:2)));
        if(grain) {
            yd-=.035*gravity;
            move(xd,yd,zd);
            if(onGround) {xd*=.5;zd*=.5;yd=0;}
            xd*=friction;zd*=friction;
        } else {
            quadSize*=Puff.GROW;
            move(xd,yd,zd);
            xd*=friction;yd*=friction;zd*=friction;
        }
    }
}
