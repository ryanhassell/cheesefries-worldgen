package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.tags.FluidTags;
import org.realisticworldgen.fabric.RiverCurrentRuntime;

/** R378. A chip of fresh wood off a beaver's teeth -- and R378's own words for it: it flies, and it "floats off
 *  downstream".
 *
 *  So it is a solid thing and it behaves as one: thrown off the trunk, tumbling, falling. Where it lands on the ground
 *  it lies a moment and is gone. Where it lands on WATER it floats: it rides the fluid's own surface, at the height the
 *  fluid says, and it goes where the water goes -- the fluid's own flow, read from the block it is on, which is zero on a
 *  still pond and real on a stream -- and it lasts long enough to be seen going. A chip on a beaver pond turns slowly
 *  where it fell; one on the stream below the dam leaves.
 *
 *  Fresh-cut wood is pale whatever the bark was, so the colour is its own: cream to tan, never the log's outside. The
 *  shape is the angular shard the ash is drawn with, which is what a chip is. */
final class ChipParticle extends SingleQuadParticle {
    /** How long a chip that has reached water is kept for at least, from the tick it landed, so it can be seen drifting. */
    static final int FLOATS=90;
    /** How much of the water's own flow it is carried at, a tick. */
    static final double CARRY=.035;
    private final float spin;
    private boolean floating;
    private ChipParticle(ClientLevel level,double x,double y,double z,double dx,double dy,double dz,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        setSize(.03F,.03F);
        float pale=.90F+random.nextFloat()*.10F,warm=random.nextFloat()*.06F;
        setColor(.86F*pale,(.72F-warm)*pale,(.50F-warm*1.5F)*pale);
        setAlpha(1);
        lifetime=46+random.nextInt(30);
        quadSize=.045F+random.nextFloat()*.035F;
        gravity=0;friction=.96F;hasPhysics=true;
        spin=(random.nextFloat()-.5F)*.5F;
        xd=dx;yd=dy;zd=dz;
    }
    static ParticleProvider<SimpleParticleType> provider(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new ChipParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;oRoll=roll;
        if(age++>=lifetime) {remove();return;}
        float life=(float)age/lifetime;
        // A solid thing does not fade in; it goes at the end, quickly.
        setAlpha(Math.min(1,(1-life)*5));
        var pos=BlockPos.containing(x,y,z);
        var fluid=level.getFluidState(pos);
        double surface=fluid.is(FluidTags.WATER)?pos.getY()+fluid.getHeight(level,pos):Double.NEGATIVE_INFINITY;
        if(y<surface) {
            if(!floating) {floating=true;lifetime=Math.max(lifetime,age+FLOATS);}
            // Riding the surface: held just under the top face, carried by the water's own flow, turning slowly.
            var river=RiverCurrentRuntime.velocity(level,pos);
            if(river!=null&&fluid.isSource()) {
                // River packets carry the same calibrated velocity that moves entities. Do not treat the unit UV
                // direction as a speed: that made a wood chip overtake even the strongest authored current.
                xd=xd*.80+river.x*.20;zd=zd*.80+river.z*.20;
            } else {
                var flow=fluid.getFlow(level,pos);
                xd=xd*.80+flow.x*CARRY;zd=zd*.80+flow.z*CARRY;
            }
            yd=(surface-.03-y)*.5;
            roll+=spin*.15F;
        } else {
            yd-=.035;
            if(!onGround) roll+=spin;
        }
        move(xd,yd,zd);
        if(onGround&&!floating) {xd*=.5;zd*=.5;}
        if(!floating) {xd*=friction;zd*=friction;}
    }
}
