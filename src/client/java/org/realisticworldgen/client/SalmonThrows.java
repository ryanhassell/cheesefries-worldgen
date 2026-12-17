package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.fish.Salmon;
import org.realisticworldgen.fabric.AtmosphereContent;
import java.util.ArrayList;
import java.util.List;

/** R378, and the half of R310 a player standing on a bank actually sees. What a fish fighting a river throws.
 *
 *  R310's run is a hundred fish working upstream and "leaping at the falls again and again and mostly failing and
 *  falling back", and at the falls it is CONCENTRATED -- which is why the bears and the eagles are all
 *  meant to be standing there. A leap that throws no water is a fish sprite briefly above a fish sprite. A leap that
 *  throws water is the thing the whole requirement is for, and it is visible from the top of the bank.
 *
 *  NOTHING IS TIMED AND NOTHING IS SENT. {@code SalmonRunGoal}'s stage lives on the server and is not synchronised,
 *  and it does not need to be, because a leap is not a flag -- it is a fish out of the water over water, which is a
 *  physical fact the client can check for itself and is exactly the kind of test R399 asks for in place of a label.
 *  Three moments come out of it, each from the same two questions asked a tick apart:
 *  <ul>
 *  <li>THE LEAVING. It was in the water and now it is not: the water it came through is thrown up after it. This is
 *      the big one, because it is the one that happens at the foot of the fall where the fish are.</li>
 *  <li>THE FLIGHT. While it is up, water comes off it -- a few drops, following it, so the arc reads as wet.</li>
 *  <li>THE FALLING BACK. It was out and now it is in: a ring and a splash where it went through. R310 says most of
 *      them fail, so this is the sound and the sight of the run more often than the leaping is.</li>
 *  </ul>
 *  A FISH FLOPPING ON A BANK IS NOT A LEAP, and the difference is the column under it: the spray is drawn at
 *  {@link Air.State#waterSurface}, which answers {@link Air#DRY} on dry land, so a stranded fish throws nothing and a
 *  leaping one throws water at the height the water really is -- R399's first and second rules, both of them the
 *  reason this asks the block rather than a heightmap or a biome.
 *
 *  Vanilla's own salmon leap nothing, so nothing here fires on a river this mod has not put a run in: what makes a
 *  fish jump is {@code SalmonRunGoal}, and this only reports it. */
final class SalmonThrows implements AirEffect {
    /** How far off a leap is worth drawing. {@link Air}'s shared list reaches 36 blocks, which is the real bound. */
    static final double FAR=36;
    /** Droplets thrown by leaving the water, by falling back into it, and off a fish in the air each tick. */
    static final double OUT=7,IN=6,WET=.35;
    /** A fish is only judged to be leaping while it is over the water it came out of and moving. */
    static final double MOVING=.04;

    private static final byte WATER=1,AIR=2;
    /** Where each fish was last tick: in the water, or out of it. */
    private final Int2ByteOpenHashMap was=new Int2ByteOpenHashMap();
    /** What each fish did this tick. */
    private record Throw(double x,double surface,double z,double dx,double dy,double dz,byte kind,double near) {}
    static final byte LEFT=1,FLYING=2,ENTERED=3;
    private final List<Throw> throwing=new ArrayList<>();
    private double total;

    @Override public String name() {return "salmon leaps";}
    @Override public double cap() {return 22;}

    @Override public double want(Air.State s) {
        throwing.clear();total=0;
        for(var entity:s.entities) {
            if(!(entity instanceof Salmon fish)) continue;
            int id=fish.getId();
            byte now=fish.isInWater()?WATER:AIR;
            boolean knew=was.containsKey(id);
            byte before=was.put(id,now);
            if(!knew) continue;
            double near=Air.fade(s.distance(fish.getX(),fish.getY(),fish.getZ()),12,FAR);
            if(near<=0) continue;
            // R399: the water's own top face at the fish's column, asked of the block. Dry land answers DRY, and a
            // fish flopping on a gravel bar throws nothing at all.
            double surface=s.waterSurface(fish.getBlockX(),fish.getBlockZ());
            if(surface<=Air.DRY) continue;
            var motion=fish.getDeltaMovement();
            if(now==AIR&&before==WATER) add(fish,surface,motion,LEFT,near,OUT);
            else if(now==WATER&&before==AIR) add(fish,surface,motion,ENTERED,near,IN);
            else if(now==AIR&&fish.getY()>surface&&motion.lengthSqr()>MOVING*MOVING) add(fish,surface,motion,FLYING,near,WET);
        }
        if(was.size()>160&&throwing.isEmpty()) was.clear();
        return total;
    }
    private void add(Entity fish,double surface,net.minecraft.world.phys.Vec3 motion,byte kind,double near,double rate) {
        throwing.add(new Throw(fish.getX(),kind==FLYING?fish.getY():surface,fish.getZ(),
                motion.x,motion.y,motion.z,kind,near));
        total+=rate*near;
    }

    @Override public void emit(Air.State s,double share) {
        if(throwing.isEmpty()||share<=0||total<=0) return;
        var random=s.random;
        for(var thrown:throwing) {
            double rate=switch(thrown.kind()) {case LEFT->OUT;case ENTERED->IN;default->WET;};
            int count=Air.count(s,share*rate*thrown.near()/total);
            for(int i=0;i<count;i++) {
                double x=thrown.x()+(random.nextDouble()-.5)*.7,z=thrown.z()+(random.nextDouble()-.5)*.7;
                double y=thrown.surface();
                if(!Air.inSight(s,x,y,z)) break;
                switch(thrown.kind()) {
                    // Out: the water follows the fish up and outward, which is what makes a leap read at distance.
                    case LEFT->Air.draw(s,random.nextInt(3)==0?AtmosphereContent.SEA_FOAM:ParticleTypes.SPLASH,
                            x,y,z,thrown.dx()*.4+(random.nextDouble()-.5)*.22,
                            Math.max(.16,thrown.dy()*.55)+random.nextDouble()*.14,
                            thrown.dz()*.4+(random.nextDouble()-.5)*.22);
                    // In: a ring on the surface and a splash out of it. The ring is what a player sees from above.
                    case ENTERED->{
                        if(i==0) Air.draw(s,AtmosphereContent.RIPPLE,thrown.x(),y+.01,thrown.z(),0,0,0);
                        else Air.draw(s,ParticleTypes.SPLASH,x,y,z,(random.nextDouble()-.5)*.25,
                                .10+random.nextDouble()*.16,(random.nextDouble()-.5)*.25);
                    }
                    // In the air: water shedding off the fish, carrying its own motion and falling away behind it.
                    default->Air.draw(s,ParticleTypes.SPLASH,
                            thrown.x()+(random.nextDouble()-.5)*.3,thrown.surface()+(random.nextDouble()-.5)*.3,
                            thrown.z()+(random.nextDouble()-.5)*.3,
                            thrown.dx()*.3,thrown.dy()*.25,thrown.dz()*.3);
                }
            }
        }
    }
}
