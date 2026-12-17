package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.particle.v1.FabricSpriteSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** R369. One midge in a swarm.
 *
 *  A midge is a dark speck that HOLDS A STATION INSIDE A BODY. It is born at a point within its swarm's column and it
 *  keeps to that point as the body moves -- rises, sinks, sways, leans, steps aside for a player -- darting round it the
 *  whole time. So every midge in a swarm is pulled toward the same moving centre plus its own offset from it, which is
 *  what makes a hundred of them read as one body that moves together rather than as a hundred specks each busy about
 *  its own birthplace, which is what this particle was before.
 *
 *  What the body lets go of, the wind takes. The pull is scaled by the swarm's {@link LivingAir.Swarm#hold}, and the
 *  part of the wind the body no longer resists carries the midge off, so a breeze getting up is seen pulling a swarm
 *  out into a streak downwind before it is gone. A midge whose swarm has gone -- its slot emptied or reused, which the
 *  GENERATION it was born into says -- lets go at once and fades.
 *
 *  A midge is a shadow against the dusk sky, so it is drawn opaque and lit by the world like anything else.
 *
 *  {@code dx} is the swarm's slot, {@code dy} how strong the swarm is where the midge was born, {@code dz} its
 *  generation. */
final class SwarmParticle extends SingleQuadParticle {
    private final int slot,generation;
    private final float full;
    private final double stationX,stationY,stationZ,dart,drag;
    private double windX,windZ,hold;
    private SwarmParticle(ClientLevel level,double x,double y,double z,double slot,double strength,double generation,FabricSpriteSet sprites) {
        super(level,x,y,z,sprites.first());
        this.slot=(int)Math.round(slot);
        this.generation=(int)Math.round(generation);
        setSize(.01F,.01F);
        float near=(float)Math.clamp(strength,0,1);
        float shade=.06F+random.nextFloat()*.08F;
        setColor(shade*1.15F,shade,shade*.85F);
        full=.75F+.2F*near;
        quadSize=.035F+random.nextFloat()*.025F;
        lifetime=60+random.nextInt(60);
        dart=.03+random.nextDouble()*.03;
        drag=AirSwarm.drag(random.nextDouble());
        var swarm=LivingAir.swarm(this.slot);
        if(swarm!=null&&swarm.live&&swarm.generation==this.generation) {
            // The station is where the midge was born, measured from the body's centre and its breathing at that moment.
            double breathe=Math.max(.5,swarm.breathe);
            stationX=(x-swarm.x)/breathe;stationY=(y-swarm.y)/breathe;stationZ=(z-swarm.z)/breathe;
            hold=swarm.hold;windX=swarm.windX;windZ=swarm.windZ;
        } else {
            stationX=stationY=stationZ=0;hold=0;
        }
        xd=(random.nextFloat()-.5F)*.03;zd=(random.nextFloat()-.5F)*.03;yd=0;
        setAlpha(0);
        gravity=0;friction=(float)AirSwarm.FRICTION;hasPhysics=false;
    }
    static ParticleProvider<SimpleParticleType> midge(FabricSpriteSet sprites) {
        return (options,level,x,y,z,dx,dy,dz,random)->new SwarmParticle(level,x,y,z,dx,dy,dz,sprites);
    }
    @Override protected Layer getLayer() {return Layer.OPAQUE;}
    @Override public void tick() {
        xo=x;yo=y;zo=z;
        if(age++>=lifetime) {remove();return;}
        var swarm=LivingAir.swarm(slot);
        boolean kept=swarm!=null&&swarm.live&&swarm.generation==generation;
        if(kept) {
            hold=swarm.hold;windX=swarm.windX;windZ=swarm.windZ;
            double breathe=swarm.breathe;
            xd+=AirSwarm.pull(x,swarm.x+stationX*breathe,hold);
            yd+=AirSwarm.pull(y,swarm.y+stationY*breathe,hold);
            zd+=AirSwarm.pull(z,swarm.z+stationZ*breathe,hold);
        } else {
            // The swarm is gone: let go, and go soon.
            hold=0;
            if(lifetime-age>14) lifetime=age+14;
        }
        float life=(float)age/lifetime;
        setAlpha(full*Math.min(1,life*6)*Math.min(1,(1-life)*3));
        // Darting, always.
        xd+=(random.nextFloat()-.5F)*dart;zd+=(random.nextFloat()-.5F)*dart;
        yd+=(random.nextFloat()-.5F)*dart*.6;
        // What the body no longer holds, the wind carries.
        xd+=AirSwarm.carry(windX,hold,drag);zd+=AirSwarm.carry(windZ,hold,drag);
        move(xd,yd,zd);
        xd*=friction;yd*=friction;zd*=friction;
    }
}
